public class Main {
    public static void main(String[] args) {
        byte[][] blocks = new byte[17][];
        for (int i = 0; i < blocks.length; i++) {
            blocks[i] = new byte[16 * 1024 * 1024];
        }
    }
}
