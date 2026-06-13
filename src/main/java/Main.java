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

            String input = reader.readLine();

            if (input == null) {
                break;
            }

            List<String> commandParts = parseCommandLine(input);

            if (commandParts.isEmpty()) {
                continue;
            }

            String command = commandParts.get(0);

            if (command.equals("exit")) {
                break;
            }

            if (command.equals("echo")) {
                handleEcho(commandParts);
            } else if (command.equals("pwd")) {
                System.out.println(currentDirectory);
            } else if (command.equals("cd")) {
                if (commandParts.size() >= 2) {
                    changeDirectory(commandParts.get(1));
                }
            } else if (command.equals("type")) {
                if (commandParts.size() >= 2) {
                    handleType(commandParts.get(1));
                }
            } else {
                runExternalCommand(commandParts);
            }
        }
    }

  private static List<String> parseCommandLine(String input) {
    List<String> arguments = new ArrayList<>();
    StringBuilder currentArgument = new StringBuilder();

    boolean insideSingleQuotes = false;
    boolean insideDoubleQuotes = false;
    boolean argumentStarted = false;

    for (int i = 0; i < input.length(); i++) {
        char ch = input.charAt(i);

        // Everything is literal inside single quotes
        if (insideSingleQuotes) {
            if (ch == '\'') {
                insideSingleQuotes = false;
            } else {
                currentArgument.append(ch);
            }

            argumentStarted = true;
            continue;
        }

        // Special backslash behavior inside double quotes
        if (insideDoubleQuotes) {
            if (ch == '"') {
                insideDoubleQuotes = false;
                argumentStarted = true;
            } else if (ch == '\\') {
                if (i + 1 < input.length()) {
                    char next = input.charAt(i + 1);

                    // Inside double quotes, only \" and \\ are escaped
                    if (next == '"' || next == '\\') {
                        currentArgument.append(next);
                        i++;
                    } else {
                        // For other characters, preserve the backslash
                        currentArgument.append('\\');
                    }
                } else {
                    currentArgument.append('\\');
                }

                argumentStarted = true;
            } else {
                currentArgument.append(ch);
                argumentStarted = true;
            }

            continue;
        }

        // Outside quotes
        if (ch == '\'') {
            insideSingleQuotes = true;
            argumentStarted = true;
        } else if (ch == '"') {
            insideDoubleQuotes = true;
            argumentStarted = true;
        } else if (ch == '\\') {
            // Outside quotes, backslash escapes any next character
            if (i + 1 < input.length()) {
                currentArgument.append(input.charAt(i + 1));
                i++;
            } else {
                currentArgument.append('\\');
            }

            argumentStarted = true;
        } else if (Character.isWhitespace(ch)) {
            if (argumentStarted) {
                arguments.add(currentArgument.toString());
                currentArgument.setLength(0);
                argumentStarted = false;
            }
        } else {
            currentArgument.append(ch);
            argumentStarted = true;
        }
    }

    if (argumentStarted) {
        arguments.add(currentArgument.toString());
    }

    return arguments;
}

    private static void handleEcho(List<String> commandParts) {
        if (commandParts.size() == 1) {
            System.out.println();
            return;
        }

        System.out.println(
                String.join(" ", commandParts.subList(1, commandParts.size()))
        );
    }

    private static void changeDirectory(String directory) {
        Path newDirectory;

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

    private static void handleType(String command) {
        if (isBuiltin(command)) {
            System.out.println(command + " is a shell builtin");
            return;
        }

        String executablePath = findExecutable(command);

        if (executablePath != null) {
            System.out.println(command + " is " + executablePath);
        } else {
            System.out.println(command + ": not found");
        }
    }

    private static boolean isBuiltin(String command) {
        return command.equals("echo")
                || command.equals("exit")
                || command.equals("type")
                || command.equals("pwd")
                || command.equals("cd");
    }

    private static String findExecutable(String command) {
        String pathEnvironment = System.getenv("PATH");

        if (pathEnvironment == null || pathEnvironment.isEmpty()) {
            return null;
        }

        String[] directories =
                pathEnvironment.split(File.pathSeparator);

        for (String directory : directories) {
            File executable = new File(directory, command);

            if (executable.isFile() && executable.canExecute()) {
                return executable.getPath();
            }
        }

        return null;
    }

    private static void runExternalCommand(
            List<String> commandParts
    ) throws Exception {

        String programName = commandParts.get(0);

        if (findExecutable(programName) == null) {
            System.out.println(programName + ": command not found");
            return;
        }

        ProcessBuilder processBuilder =
                new ProcessBuilder(commandParts);

        processBuilder.directory(currentDirectory.toFile());
        processBuilder.inheritIO();

        Process process = processBuilder.start();
        process.waitFor();
    }
}