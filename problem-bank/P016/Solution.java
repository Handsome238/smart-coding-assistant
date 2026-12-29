import java.util.*;

public class Solution {
    public static boolean solve(String s) {
        Deque<Character> stack = new ArrayDeque<>();
        for (char c : s.toCharArray()) {
            int i = "([{".indexOf(c);
            if (i >= 0) stack.push(")]}".charAt(i));
            else if (stack.isEmpty() || stack.pop() != c) return false;
        }
        return stack.isEmpty();
    }
}
