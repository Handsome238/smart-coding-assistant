public class Solution {
    public static int countNegative(int[] nums) {
        int count = 0;
                for (int x : nums) {
                    if (x < 0) count++;
                }
                return count;
    }
}
