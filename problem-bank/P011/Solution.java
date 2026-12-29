import java.util.*;

public class Solution {
    public static int solve(int[] nums) {
        int best = nums[0], tail = best;
        for (int i = 1; i < nums.length; i++) {
            tail = Math.max(nums[i], tail + nums[i]);
            best = Math.max(best, tail);
        }
        return best;
    }
}
