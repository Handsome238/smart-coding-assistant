import java.util.HashMap;

public class Solution {
    private static class Frequency {
        static int toStringCalls;
        int count;

        @Override
        public String toString() {
            toStringCalls++;
            throw new AssertionError("Unexpected toString call");
        }
    }

    public static int countSubarrays(int[] nums, int k) {
        HashMap<Integer, Frequency> frequencies = new HashMap<>();
        Frequency initial = new Frequency();
        initial.count = 1;
        frequencies.put(0, initial);
        int prefix = 0;
        int count = 0;
        for (int value : nums) {
            prefix += value;
            Frequency match = frequencies.get(prefix - k);
            if (match != null) {
                count += match.count;
            }
            Frequency current = frequencies.getOrDefault(prefix, new Frequency());
            current.count++;
            frequencies.put(prefix, current);
        }
        int toStringCalls = Frequency.toStringCalls;
        if (toStringCalls != 0) {
            throw new AssertionError("Debugger called toString");
        }
        return count;
    }
}
