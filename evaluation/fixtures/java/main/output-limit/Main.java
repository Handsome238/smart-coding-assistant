public class Main {
    public static void main(String[] args) {
        String block = "x".repeat(1024);
        for (int i = 0; i < 65; i++) {
            System.out.print(block);
        }
        System.out.flush();
    }
}
