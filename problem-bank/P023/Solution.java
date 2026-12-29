import java.util.*;

public class Solution {
    public static int solve(int[] nums) {
        int[] dist = new int[nums.length];
        Arrays.fill(dist, -1);
        Queue<Integer> q = new ArrayDeque<>();
        q.add(0);
        dist[0] = 0;
        while (!q.isEmpty()) {
            int i = q.remove();
            if (i == nums.length - 1) return dist[i];
            for (int j : new int[]{i + nums[i], i - nums[i]}) {
                if (j >= 0 && j < nums.length && dist[j] < 0) {
                    dist[j] = dist[i] + 1;
                    q.add(j);
                }
            }
        }
        return -1;
    }
}
