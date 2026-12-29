import java.util.*;

public class Solution {
    public static int[] solve(int[] nums) {
        int[] out = new int[nums.length];
        Arrays.fill(out, -1);
        Deque<Integer> stack = new ArrayDeque<>();
        for (int i = 0; i < nums.length; i++) {
            while (!stack.isEmpty() && nums[stack.peek()] < nums[i]) out[stack.pop()] = nums[i];
            stack.push(i);
        }
        return out;
    }
}
