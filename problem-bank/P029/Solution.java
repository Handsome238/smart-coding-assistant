import java.util.*;

public class Solution {
    public static int solve(int[] nums) {
        Deque<Integer> stack = new ArrayDeque<>();
        int best = 0;
        for (int i = 0; i <= nums.length; i++) {
            int h = i == nums.length ? 0 : nums[i];
            while (!stack.isEmpty() && nums[stack.peek()] > h) {
                int height = nums[stack.pop()];
                int left = stack.isEmpty() ? 0 : stack.peek() + 1;
                best = Math.max(best, height * (i - left));
            }
            stack.push(i);
        }
        return best;
    }
}
