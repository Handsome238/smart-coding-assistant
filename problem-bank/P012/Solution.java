import java.util.*;

public class Solution {
    public static int solve(String s) {
        Map<Character, Integer> next = new HashMap<>();
        int start = 0, best = 0;
        for (int i = 0; i < s.length(); i++) {
            Integer after = next.put(s.charAt(i), i + 1);
            if (after != null) start = Math.max(start, after);
            best = Math.max(best, i - start + 1);
        }
        return best;
    }
}
