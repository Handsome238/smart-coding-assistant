public class Solution {
    /**
     * 使用二分查找返回 target 第一次出现的位置，不存在则返回 -1。
     *
     * @param nums 按非递减顺序排列的整数数组
     * @param target 需要查找的目标值
     * @return target 第一次出现的下标；不存在时返回 -1
     */
    public static int solve(int[] nums, int target) {
        int left = 0;
        int right = nums.length - 1;
        int answer = -1;

        while (left <= right) {
            int mid = left + (right - left) / 2;

            if (nums[mid] == target) {
                answer = mid;
                right = mid - 1;
            } else if (nums[mid] < target) {
                left = mid + 1;
            } else {
                right = mid - 1;
            }
        }

        return answer;
    }
}
