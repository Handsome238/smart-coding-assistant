public class Solution {
    public static double average(int[] nums) {
        long sum = 0;
                for (int x : nums) sum += x;
                return (double) sum / nums.length;
    }
}
