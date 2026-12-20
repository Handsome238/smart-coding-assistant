public class Solution {
    /**
     * 返回整数数组中所有元素的总和。
     *
     * @param nums 整数数组
     * @return 数组元素总和
     */
    public static long solve(int[] nums) {
        long sum = 0;

        for (int num : nums) {
            sum += num;
        }

        return sum;
    }
}
