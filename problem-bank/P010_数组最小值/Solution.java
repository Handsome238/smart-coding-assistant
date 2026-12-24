public class Solution {
    /**
     * 返回非空整数数组中的最小值。
     *
     * @param nums 非空整数数组
     * @return 数组中的最小元素
     */
    public static int solve(int[] nums) {
        int min = nums[0];

        for (int i = 1; i < nums.length; i++) {
            if (nums[i] < min) {
                min = nums[i];
            }
        }

        return min;
    }
}
