public class Solution {
    public static boolean isNonDecreasing(int[] nums) {
        for (int i = 1; i < nums.length; i++) {
                    if (nums[i] < nums[i - 1]) return false;
                }
                return true;
    }
}
