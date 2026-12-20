package app.studybuddy.common;

import java.sql.SQLException;
import java.util.ArrayList;
import java.util.List;

/**
 * 로그에 남길 예외 요약 (R44). 예외 메시지에는 SQL 바인드 값(청크 본문·임베딩)이나 모델 입력이 들어갈 수 있어서
 * DEBUG 보다 높은 수준에는 예외 종류와 SQLState 만 남긴다. 전체 예외(스택·메시지)는 DEBUG 로만 남긴다.
 */
public final class LogSafe {

    private LogSafe() {
    }

    /** 예: {@code DuplicateKeyException <- BatchUpdateException <- PSQLException [sqlState=23505]} */
    public static String describe(Throwable e) {
        List<String> names = new ArrayList<>();
        String sqlState = null;
        Throwable t = e;
        for (int depth = 0; t != null && depth < 8; depth++, t = t.getCause()) {
            names.add(t.getClass().getSimpleName());
            if (sqlState == null && t instanceof SQLException sql && sql.getSQLState() != null) {
                sqlState = sql.getSQLState();
            }
            if (t.getCause() == t) {
                break;
            }
        }
        return String.join(" <- ", names) + (sqlState == null ? "" : " [sqlState=" + sqlState + "]") + where(e);
    }

    /** 이 애플리케이션 코드에서 예외가 지나간 첫 위치 (메시지 없이 찾아갈 수 있게). */
    private static String where(Throwable e) {
        for (StackTraceElement f : e.getStackTrace()) {
            if (f.getClassName().startsWith("app.studybuddy.")) {
                String cls = f.getClassName().substring(f.getClassName().lastIndexOf('.') + 1);
                return " at " + cls + "." + f.getMethodName() + ":" + f.getLineNumber();
            }
        }
        return "";
    }
}
