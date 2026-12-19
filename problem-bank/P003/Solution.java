public class Solution {
    /**
     * 判断字符串是否为回文串。
     *
     * @param s 仅包含小写英文字母的非空字符串
     * @return 如果是回文串则返回true，否则返回false
     */
    public static boolean solve(String s) {
        int left = 0;
        int right = s.length() - 1;

        while (left < right) {
            if (s.charAt(left) != s.charAt(right)) {
                return false;
            }
            left++;
            right--;
        }

        return true;
    }
}
