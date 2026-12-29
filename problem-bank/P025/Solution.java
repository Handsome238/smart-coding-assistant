import java.util.*;

public class Solution {
    public static int solve(String a, String b) {
        int[] dp = new int[b.length() + 1];
        for (int j = 0; j < dp.length; j++) dp[j] = j;
        for (int i = 1; i <= a.length(); i++) {
            int diag = dp[0];
            dp[0] = i;
            for (int j = 1; j < dp.length; j++) {
                int top = dp[j];
                dp[j] = a.charAt(i - 1) == b.charAt(j - 1) ? diag
                        : 1 + Math.min(diag, Math.min(top, dp[j - 1]));
                diag = top;
            }
        }
        return dp[b.length()];
    }
}
