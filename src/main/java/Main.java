import java.io.BufferedReader;
import java.io.File;
import java.io.InputStreamReader;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.Paths;
import java.util.ArrayList;
import java.util.List;

public class Main {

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
            } else if (command.startsWith("cd ")) {
                changeDirectory(command.substring(3));
            } else if (command.startsWith("type ")) {
                handleType(command.substring(5).trim());
            } else {
                runExternalCommand(command);
            }
        }
    }

   private static void changeDirectory(String directory) {
    Path newDirectory;

    // Handle home directory
    if (directory.equals("~")) {
        String home = System.getenv("HOME");

        if (home == null || home.isEmpty()) {
            System.out.println("cd: ~: No such file or directory");
            return;
        }

        newDirectory = Paths.get(home);
    } else {
        Path requestedPath = Paths.get(directory);

        if (requestedPath.isAbsolute()) {
            newDirectory = requestedPath;
        } else {
            newDirectory = currentDirectory.resolve(requestedPath);
        }
    }

    newDirectory = newDirectory.toAbsolutePath().normalize();

    if (Files.isDirectory(newDirectory)) {
        currentDirectory = newDirectory;
    } else {
        System.out.println(
                "cd: " + directory + ": No such file or directory"
        );
    }
}

    private static void handleType(String cmd) {
        if (isBuiltin(cmd)) {
            System.out.println(cmd + " is a shell builtin");
            return;
        }

        String path = findExecutable(cmd);

        if (path != null) {
            System.out.println(cmd + " is " + path);
        } else {
            System.out.println(cmd + ": not found");
        }
    }

    private static boolean isBuiltin(String cmd) {
        return cmd.equals("echo")
                || cmd.equals("exit")
                || cmd.equals("type")
                || cmd.equals("pwd")
                || cmd.equals("cd");
    }

    private static String findExecutable(String cmd) {
        String pathEnv = System.getenv("PATH");

        if (pathEnv == null || pathEnv.isEmpty()) {
            return null;
        }

        String[] directories = pathEnv.split(File.pathSeparator);

        for (String directory : directories) {
            File file = new File(directory, cmd);

            if (file.isFile() && file.canExecute()) {
                return file.getPath();
            }
        }

        return null;
    }

    private static void runExternalCommand(String command) throws Exception {
    String trimmedCommand = command.trim();

    if (trimmedCommand.isEmpty()) {
        return;
    }

    String[] parts = trimmedCommand.split("\\s+");
    String programName = parts[0];

    // Check whether the executable exists in PATH
    String executablePath = findExecutable(programName);

    if (executablePath == null) {
        System.out.println(programName + ": command not found");
        return;
    }

    List<String> commandParts = new ArrayList<>();

    // Keep the original program name as argument #0
    for (String part : parts) {
        commandParts.add(part);
    }

    ProcessBuilder processBuilder = new ProcessBuilder(commandParts);
    processBuilder.directory(currentDirectory.toFile());
    processBuilder.inheritIO();

    Process process = processBuilder.start();
    process.waitFor();
  }
}