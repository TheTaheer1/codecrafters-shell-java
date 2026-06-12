import java.io.BufferedReader;
import java.io.InputStreamReader;

public class Main {
    public static void main(String[] args) throws Exception {
        BufferedReader reader = new BufferedReader(new InputStreamReader(System.in));

        while (true) {
            System.out.print("$ ");

            String command = reader.readLine();

            if (command == null) {
                break;
            }

            if (command.equals("exit") || command.equals("exit 0")) {
                break;
            }

            if (command.equals("echo")) {
                System.out.println();
            } 
            else if (command.startsWith("echo ")) {
                System.out.println(command.substring(5));
            } 
            else if (command.startsWith("type ")) {
                String cmd = command.substring(5).trim();

                if (cmd.equals("echo") || cmd.equals("exit") || cmd.equals("type")) {
                    System.out.println(cmd + " is a shell builtin");
                } else {
                    System.out.println(cmd + ": not found");
                }
            } 
            else {
                System.out.println(command + ": command not found");
            }
        }
    }
}