import java.util.*;

public class Solution {
    public static boolean hasTwoSum(int[] nums, int target) {
        Set<Long> seen = new HashSet<>();
        for (int x : nums) {
            if (seen.contains((long) target - x)) return true;
            seen.add((long) x);
        }
        return false;
    }
}
