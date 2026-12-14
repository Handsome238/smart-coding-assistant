import java.util.HashMap;

public class Solution {
    public static int countSubarrays(int[] nums, int k) {
        HashMap<Integer, Integer> frequencies = new HashMap<>();
        frequencies.put(0, 1);
        int prefix = 0;
        int count = 0;
        for (int value : nums) {
            prefix += value;
            count += frequencies.getOrDefault(prefix - k, 0);
            frequencies.put(prefix, frequencies.getOrDefault(prefix, 0) + 1);
        }
        return count;
    }
}
