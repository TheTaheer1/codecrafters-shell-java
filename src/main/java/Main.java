import java.io.BufferedReader;
import java.io.File;
import java.io.InputStreamReader;
import java.nio.file.Path;
import java.nio.file.Paths;
import java.util.ArrayList;
import java.util.List;

public class Main {

    // Current working directory of our shell
    private static Path currentDirectory =
            Paths.get("").toAbsolutePath().normalize();

    public static void main(String[] args) throws Exception {
        BufferedReader reader =
                new BufferedReader(new InputStreamReader(System.in));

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
            } else if (command.startsWith("echo ")) {
                System.out.println(command.substring(5));
            } else if (command.equals("pwd")) {
                System.out.println(currentDirectory);
            } else if (command.startsWith("type ")) {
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
            } else {
                runExternalCommand(command);
            }
        }
    }

    private static boolean isBuiltin(String cmd) {
        return cmd.equals("echo")
                || cmd.equals("exit")
                || cmd.equals("type")
                || cmd.equals("pwd");
    }

    private static String findExecutable(String cmd) {
        String pathEnv = System.getenv("PATH");

        if (pathEnv == null || pathEnv.isEmpty()) {
            return null;
        }

        String[] directories = pathEnv.split(File.pathSeparator);

        for (String directory : directories) {
            File file = new File(directory, cmd);

            if (file.exists() && file.isFile() && file.canExecute()) {
                return file.getPath();
            }
        }

        return null;
    }

    private static void runExternalCommand(String command) throws Exception {
        String[] parts = command.trim().split("\\s+");

        if (parts.length == 0 || parts[0].isEmpty()) {
            return;
        }

        String programName = parts[0];

        if (findExecutable(programName) == null) {
            System.out.println(programName + ": command not found");
            return;
        }

        List<String> commandParts = new ArrayList<>();

        for (String part : parts) {
            commandParts.add(part);
        }

        ProcessBuilder processBuilder = new ProcessBuilder(commandParts);

        // Run external programs from the shell's current directory
        processBuilder.directory(currentDirectory.toFile());
        processBuilder.inheritIO();

        Process process = processBuilder.start();
        process.waitFor();
    }
}