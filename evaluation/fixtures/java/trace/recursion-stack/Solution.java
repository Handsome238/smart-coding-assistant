public class Solution {
    public static int sumTo(int n) {
        if (n <= 1) {
            return n;
        }
        return n + sumTo(n - 1);
    }
}
