import java.util.*;

public class Solution {
    public static int solve(int n) {
        return dfs(new int[n], 0);
    }

    private static int dfs(int[] col, int row) {
        if (row == col.length) return 1;
        int count = 0;
        outer: for (int c = 0; c < col.length; c++) {
            for (int r = 0; r < row; r++) {
                int delta = Math.abs(c - col[r]);
                if (delta == 0 || delta == row - r) continue outer;
            }
            col[row] = c;
            count += dfs(col, row + 1);
        }
        return count;
    }
}
