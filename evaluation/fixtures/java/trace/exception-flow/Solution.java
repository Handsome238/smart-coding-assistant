public class Solution {
    public static int sumNonNegative(int[] nums) {
        int sum = 0;
        for (int value : nums) {
            if (value < 0) {
                throw new IllegalArgumentException("negative value");
            }
            sum += value;
        }
        return sum;
    }
}
