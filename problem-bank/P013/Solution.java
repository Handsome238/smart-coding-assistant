import java.util.*;

public class Solution {
    public static int solve(int[] nums, int k) {
        Map<Integer, Integer> freq = new HashMap<>();
        freq.put(0, 1);
        int prefix = 0, total = 0;
        for (int x : nums) {
            prefix += x;
            total += freq.getOrDefault(prefix - k, 0);
            freq.merge(prefix, 1, Integer::sum);
        }
        return total;
    }
}
