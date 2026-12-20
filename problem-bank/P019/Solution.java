public class Solution {
    public static boolean contains(int[] nums, int target) {
        for (int x : nums) if (x == target) return true;
                return false;
    }
}
