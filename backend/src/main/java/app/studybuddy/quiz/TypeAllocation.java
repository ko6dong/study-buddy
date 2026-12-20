package app.studybuddy.quiz;

import java.util.ArrayList;
import java.util.EnumMap;
import java.util.List;
import java.util.Map;

/** 유형 배분 (R25): types 순서대로 돌아가며 배정. 보충 때는 모자란 유형만 같은 방식으로. */
public final class TypeAllocation {

    private TypeAllocation() {
    }

    public static Map<QuestionType, Integer> targets(List<QuestionType> types, int count) {
        Map<QuestionType, Integer> out = new EnumMap<>(QuestionType.class);
        for (int i = 0; i < count; i++) {
            out.merge(types.get(i % types.size()), 1, Integer::sum);
        }
        return out;
    }

    /** 이번 라운드에 요청할 유형 순서. 길이 = need. */
    public static List<QuestionType> sequence(List<QuestionType> types, int count, Map<QuestionType, Integer> accepted,
                                              int need) {
        Map<QuestionType, Integer> deficit = new EnumMap<>(QuestionType.class);
        targets(types, count).forEach((t, n) -> deficit.put(t, Math.max(0, n - accepted.getOrDefault(t, 0))));
        List<QuestionType> out = new ArrayList<>();
        boolean progressed = true;
        while (out.size() < need && progressed) {
            progressed = false;
            for (QuestionType t : types) {
                if (out.size() >= need) {
                    break;
                }
                int d = deficit.getOrDefault(t, 0);
                if (d > 0) {
                    out.add(t);
                    deficit.put(t, d - 1);
                    progressed = true;
                }
            }
        }
        // 유형별로는 다 찼는데 전체가 모자라면(넘친 유형이 있었던 경우) 처음 순서대로 채운다.
        for (int i = 0; out.size() < need; i++) {
            out.add(types.get(i % types.size()));
        }
        return out;
    }
}
