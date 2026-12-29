import java.util.*;

public class Solution {
    public static int[] solve(int[] a, int[] b) {
        int[] out = new int[a.length + b.length];
        int i = 0, j = 0;
        for (int k = 0; k < out.length; k++) {
            out[k] = j == b.length || (i < a.length && a[i] <= b[j]) ? a[i++] : b[j++];
        }
        return out;
    }
}
