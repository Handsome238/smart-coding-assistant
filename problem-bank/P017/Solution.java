public class Solution {
    public static long sumEven(int[] nums) {
        long sum = 0;
                for (int x : nums) if (x % 2 == 0) sum += x;
                return sum;
    }
}
