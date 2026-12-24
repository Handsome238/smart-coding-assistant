public class Solution {
    /**
     * 返回数组中偶数元素的个数。
     *
     * @param nums 整数数组
     * @return 偶数元素的数量
     */
    public static int solve(int[] nums) {
        int count = 0;

        for (int num : nums) {
            if (num % 2 == 0) {
                count++;
            }
        }

        return count;
    }
}
