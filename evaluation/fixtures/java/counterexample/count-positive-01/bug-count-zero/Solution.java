public class Solution {
    public static int countPositive(int[] nums) {
        int count = 0;
        for (int x : nums) {
            if (x >= 0) {
                count++;
            }
        }
        return count;
    }
}
