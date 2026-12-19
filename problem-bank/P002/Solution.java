public class Solution {
    /**
     * 统计数组中大于0的元素个数。
     *
     * @param nums 整数数组
     * @return 正数的个数
     */
    public static int solve(int[] nums) {
        int count = 0;

        for (int i = 0; i < nums.length; i++) {
            if (nums[i] > 0) {
                count++;
            }
        }

        return count;
    }
}
