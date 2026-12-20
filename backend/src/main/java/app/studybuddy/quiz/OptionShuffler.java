package app.studybuddy.quiz;

import java.security.SecureRandom;
import java.util.Random;

/** 객관식 보기 섞기 난수원 (R30). 테스트에서 고정 순열로 바꿔 끼운다. */
@FunctionalInterface
public interface OptionShuffler {

    /** 길이 n 의 순열. 결과 i 번째 자리에 원래 p[i] 번째 보기가 온다. */
    int[] permutation(int n);

    static OptionShuffler random() {
        Random rnd = new SecureRandom();
        return n -> {
            int[] p = new int[n];
            for (int i = 0; i < n; i++) {
                p[i] = i;
            }
            for (int i = n - 1; i > 0; i--) {
                int j = rnd.nextInt(i + 1);
                int t = p[i];
                p[i] = p[j];
                p[j] = t;
            }
            return p;
        };
    }
}
