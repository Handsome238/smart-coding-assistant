public class Solution {
    public static int countOccurrences(int[] nums, int target) {
        int count = 0;
                for (int x : nums) if (x == target) count++;
                return count;
    }
}
