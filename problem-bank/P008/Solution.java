public class Solution {
    /**
     * 返回字符串反转后的结果。
     *
     * @param s 输入字符串
     * @return 字符顺序反转后的字符串
     */
    public static String solve(String s) {
        return new StringBuilder(s).reverse().toString();
    }
}
