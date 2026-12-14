public class Solution {
    public static int sum(int[] nums) {
        long large = 9007199254740993L;
        boolean hasNegative = false;
        String stage = "start";
        int sum = 0;
        int index = 0;
        for (int value : nums) {
            stage = "accumulate";
            hasNegative = hasNegative || value < 0;
            sum += value;
            nums[index] = sum;
            index++;
        }
        stage = "done";
        return sum;
    }
}
