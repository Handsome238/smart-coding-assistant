import java.io.InputStreamReader;
import java.io.OutputStreamWriter;
import java.nio.charset.StandardCharsets;

public class Main {
    public static void main(String[] args) throws java.io.IOException {
        InputStreamReader input = new InputStreamReader(System.in, StandardCharsets.UTF_8);
        OutputStreamWriter output = new OutputStreamWriter(System.out, StandardCharsets.UTF_8);
        input.transferTo(output);
        output.flush();
    }
}
