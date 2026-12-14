public class Solution {
    public static int maxValue(int[] nums) {
        int max = nums[0];
        for (int i = 0; i < nums.length - 1; i++) {
            max = Math.max(max, nums[i]);
        }
        return max;
    }
}
