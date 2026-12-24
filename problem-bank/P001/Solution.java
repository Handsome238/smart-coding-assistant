public class Solution {
    /**
     * 返回非空整数数组中的最大值。
     *
     * @param nums 非空整数数组
     * @return 数组中的最大元素
     */
    public static int solve(int[] nums) {
        int max = nums[0];

        for (int i = 1; i < nums.length; i++) {
            if (nums[i] > max) {
                max = nums[i];
            }
        }

        return max;
    }
}
