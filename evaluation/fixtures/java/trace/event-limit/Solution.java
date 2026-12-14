public class Solution {
    public static int accumulate(int start) {
        int total = start;
        for (int i = 0; i < 1000; i++) {
            total += i;
        }
        return total;
    }
}
