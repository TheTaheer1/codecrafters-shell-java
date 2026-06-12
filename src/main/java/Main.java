import java.io.BufferedReader;
import java.io.File;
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

                if (isBuiltin(cmd)) {
                    System.out.println(cmd + " is a shell builtin");
                } else {
                    String path = findExecutable(cmd);

                    if (path != null) {
                        System.out.println(cmd + " is " + path);
                    } else {
                        System.out.println(cmd + ": not found");
                    }
                }
            } 
            else {
                System.out.println(command + ": command not found");
            }
        }
    }

    private static boolean isBuiltin(String cmd) {
        return cmd.equals("echo") || cmd.equals("exit") || cmd.equals("type");
    }

    private static String findExecutable(String cmd) {
        String pathEnv = System.getenv("PATH");

        if (pathEnv == null || pathEnv.isEmpty()) {
            return null;
        }

        String[] directories = pathEnv.split(File.pathSeparator);

        for (String dir : directories) {
            File file = new File(dir, cmd);

            if (file.exists() && file.isFile() && file.canExecute()) {
                return file.getPath();
            }
        }

        return null;
    }
}