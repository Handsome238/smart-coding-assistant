import java.util.Scanner;

public class Main {
    public static void main(String[] args) {
        Scanner scanner = new Scanner(System.in);
        int index = scanner.hasNextInt() ? scanner.nextInt() : 2;
        int[] values = {10, 20};
        System.out.println(values[index]);
    }
}
