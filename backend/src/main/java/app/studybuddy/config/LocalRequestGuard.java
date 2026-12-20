package app.studybuddy.config;

import java.io.IOException;
import java.net.URI;
import java.nio.charset.StandardCharsets;
import java.util.LinkedHashSet;
import java.util.Locale;
import java.util.Map;
import java.util.Set;

import app.studybuddy.common.ErrorCode;
import app.studybuddy.common.ProblemBody;
import jakarta.servlet.FilterChain;
import jakarta.servlet.ServletException;
import jakarta.servlet.http.HttpServletRequest;
import jakarta.servlet.http.HttpServletResponse;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import tools.jackson.databind.ObjectMapper;

import org.springframework.beans.factory.annotation.Value;
import org.springframework.boot.autoconfigure.condition.ConditionalOnWebApplication;
import org.springframework.boot.web.server.context.WebServerInitializedEvent;
import org.springframework.context.event.EventListener;
import org.springframework.core.Ordered;
import org.springframework.core.annotation.Order;
import org.springframework.http.MediaType;
import org.springframework.stereotype.Component;
import org.springframework.web.filter.OncePerRequestFilter;

/**
 * 로컬 전용 서버를 다른 웹사이트로부터 지킨다.
 * <ol>
 *   <li>DNS 리바인딩: Host 헤더가 이 서버 주소(127.0.0.1·localhost·[::1] + 이 서버 포트)이거나
 *       {@code study-buddy.web.extra-origins} 의 host:port 가 아니면 403 FORBIDDEN_HOST.
 *       (Vite 개발 프록시는 changeOrigin=false 라 브라우저의 Host 127.0.0.1:5173 을 그대로 넘긴다.)</li>
 *   <li>CSRF: POST·PUT·PATCH·DELETE 는 Origin 헤더가 있으면 허용 출처여야 하고,
 *       {@code X-Study-Buddy} 헤더가 있어야 한다. 이 헤더는 다른 사이트가 사전 요청(preflight) 없이 붙일 수 없어,
 *       Origin 이 빠진 단순 요청(form POST 등)도 막는다. 어기면 403 FORBIDDEN_ORIGIN.</li>
 * </ol>
 */
@Component
@ConditionalOnWebApplication(type = ConditionalOnWebApplication.Type.SERVLET)
@Order(Ordered.HIGHEST_PRECEDENCE)
public class LocalRequestGuard extends OncePerRequestFilter {

    public static final String CLIENT_HEADER = "X-Study-Buddy";
    private static final Logger log = LoggerFactory.getLogger(LocalRequestGuard.class);
    private static final Set<String> LOCAL_HOSTS = Set.of("127.0.0.1", "localhost", "[::1]");
    private static final Set<String> STATE_CHANGING = Set.of("POST", "PUT", "PATCH", "DELETE");

    private final ObjectMapper json;
    private final Set<String> extraOrigins = new LinkedHashSet<>();
    private final Set<String> extraAuthorities = new LinkedHashSet<>();
    private final Set<Integer> serverPorts = new java.util.concurrent.CopyOnWriteArraySet<>();

    public LocalRequestGuard(ObjectMapper json, StudyBuddyProperties props,
                             @Value("${server.port:8080}") int configuredPort) {
        this.json = json;
        if (configuredPort > 0) {
            serverPorts.add(configuredPort);
        }
        if (props.web() != null && props.web().extraOrigins() != null) {
            for (String o : props.web().extraOrigins()) {
                String origin = normalizeOrigin(o);
                if (origin == null) {
                    throw new IllegalStateException("study-buddy.web.extra-origins 값이 올바르지 않습니다: " + o);
                }
                extraOrigins.add(origin);
                extraAuthorities.add(origin.substring(origin.indexOf("://") + 3));
            }
        }
    }

    /** 실제로 열린 포트(server.port=0 등)도 받는다. */
    @EventListener
    public void onWebServer(WebServerInitializedEvent event) {
        if (event.getWebServer().getPort() > 0) {
            serverPorts.add(event.getWebServer().getPort());
        }
    }

    @Override
    protected void doFilterInternal(HttpServletRequest req, HttpServletResponse res, FilterChain chain)
            throws ServletException, IOException {
        String host = req.getHeader("Host");
        if (host == null || host.isBlank()) {
            host = req.getServerName() + ":" + req.getServerPort();
        }
        if (!hostAllowed(host)) {
            log.warn("허용하지 않는 Host 로 온 요청을 거부했습니다: {} {}", req.getMethod(), req.getRequestURI());
            reject(req, res, ErrorCode.FORBIDDEN_HOST,
                    "이 서버는 127.0.0.1·localhost 주소로만 접속할 수 있습니다. 브라우저 주소창의 주소를 확인하세요.");
            return;
        }
        if (STATE_CHANGING.contains(req.getMethod().toUpperCase(Locale.ROOT))) {
            String origin = req.getHeader("Origin");
            if (origin != null && !originAllowed(origin)) {
                log.warn("허용하지 않는 Origin 의 쓰기 요청을 거부했습니다: {} {}", req.getMethod(), req.getRequestURI());
                reject(req, res, ErrorCode.FORBIDDEN_ORIGIN,
                        "다른 웹사이트에서 보낸 쓰기 요청은 받지 않습니다. study-buddy 화면에서 다시 시도하세요.");
                return;
            }
            if (req.getHeader(CLIENT_HEADER) == null) {
                reject(req, res, ErrorCode.FORBIDDEN_ORIGIN,
                        "쓰기 요청에는 " + CLIENT_HEADER + " 헤더가 있어야 합니다. study-buddy 화면이나 MCP 도구로 요청하세요.");
                return;
            }
        }
        chain.doFilter(req, res);
    }

    boolean hostAllowed(String hostHeader) {
        String authority = hostHeader.strip().toLowerCase(Locale.ROOT);
        if (extraAuthorities.contains(authority)) {
            return true;
        }
        String host;
        int port;
        int colon = authority.lastIndexOf(':');
        if (colon > authority.lastIndexOf(']')) {
            host = authority.substring(0, colon);
            try {
                port = Integer.parseInt(authority.substring(colon + 1));
            } catch (NumberFormatException e) {
                return false;
            }
        } else {
            host = authority;
            port = 80;
        }
        return LOCAL_HOSTS.contains(host) && serverPorts.contains(port);
    }

    boolean originAllowed(String originHeader) {
        String origin = normalizeOrigin(originHeader);
        if (origin == null) {
            return false; // "null"(sandbox·file://) 등
        }
        if (extraOrigins.contains(origin)) {
            return true;
        }
        if (!origin.startsWith("http://")) {
            return false;
        }
        return hostAllowed(origin.substring("http://".length()));
    }

    /** scheme://host:port 로 맞춘다 (기본 포트는 생략하지 않는다). 형식이 틀리면 null. */
    static String normalizeOrigin(String s) {
        if (s == null) {
            return null;
        }
        try {
            URI u = URI.create(s.strip());
            String scheme = u.getScheme();
            String host = u.getHost();
            if (scheme == null || host == null || (u.getPath() != null && !u.getPath().isEmpty() && !u.getPath().equals("/"))
                    || u.getQuery() != null || u.getUserInfo() != null) {
                return null;
            }
            scheme = scheme.toLowerCase(Locale.ROOT);
            if (!scheme.equals("http") && !scheme.equals("https")) {
                return null;
            }
            int port = u.getPort() > 0 ? u.getPort() : (scheme.equals("https") ? 443 : 80);
            return scheme + "://" + host.toLowerCase(Locale.ROOT) + ":" + port;
        } catch (IllegalArgumentException e) {
            return null;
        }
    }

    private void reject(HttpServletRequest req, HttpServletResponse res, ErrorCode code, String detail)
            throws IOException {
        res.setStatus(code.status().value());
        res.setContentType(MediaType.APPLICATION_PROBLEM_JSON_VALUE);
        res.setCharacterEncoding(StandardCharsets.UTF_8.name());
        res.getWriter().write(json.writeValueAsString(ProblemBody.of(code, detail, req.getRequestURI(), Map.of())));
    }
}
