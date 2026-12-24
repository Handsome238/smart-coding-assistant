public class Solution {
    /**
     * 计算每次爬1级或2级台阶时，爬到第n级的不同方法数。
     *
     * @param n 楼梯总级数，范围为1到45
     * @return 不同爬楼梯方法数
     */
    public static int solve(int n) {
        if (n <= 2) {
            return n;
        }

        int prev2 = 1;
        int prev1 = 2;

        for (int i = 3; i <= n; i++) {
            int current = prev1 + prev2;
            prev2 = prev1;
            prev1 = current;
        }

        return prev1;
    }
}
