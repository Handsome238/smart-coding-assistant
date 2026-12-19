public class Solution {
    /**
     * 统计按非递减顺序排列的数组中不同元素的个数。
     *
     * @param nums 非空且按非递减顺序排列的整数数组
     * @return 不同元素的个数
     */
    public static int solve(int[] nums) {
        if (nums.length == 0) {
            return 0;
        }

        int count = 1;

        for (int i = 1; i < nums.length; i++) {
            if (nums[i] != nums[i - 1]) {
                count++;
            }
        }

        return count;
    }
}
