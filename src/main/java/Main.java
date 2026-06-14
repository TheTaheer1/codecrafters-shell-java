import java.io.BufferedReader;
import java.io.File;
import java.io.IOException;
import java.io.InputStreamReader;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.Paths;
import java.nio.file.StandardOpenOption;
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

            String stdoutFile = null;
            String stderrFile = null;

            boolean appendStdout = false;

            List<String> actualCommandParts = new ArrayList<>();

            for (int i = 0; i < commandParts.size(); i++) {
                String token = commandParts.get(i);

                // Overwrite stdout
                if (token.equals(">") || token.equals("1>")) {
                    if (i + 1 < commandParts.size()) {
                        stdoutFile = commandParts.get(++i);
                        appendStdout = false;
                    }
                }

                // Append stdout
                else if (token.equals(">>") || token.equals("1>>")) {
                    if (i + 1 < commandParts.size()) {
                        stdoutFile = commandParts.get(++i);
                        appendStdout = true;
                    }
                }

                // Overwrite stderr
                else if (token.equals("2>")) {
                    if (i + 1 < commandParts.size()) {
                        stderrFile = commandParts.get(++i);
                    }
                }

                // Normal command or argument
                else {
                    actualCommandParts.add(token);
                }
            }

            commandParts = actualCommandParts;

            if (commandParts.isEmpty()) {
                continue;
            }

            String command = commandParts.get(0);

            /*
             * Builtins don't create a child process.
             * If stderr is redirected but no error occurs,
             * create or empty the stderr file.
             */
            if (isBuiltin(command) && stderrFile != null) {
                truncateFile(stderrFile);
            }

            if (command.equals("exit")) {
                break;
            }

            if (command.equals("echo")) {
                handleEcho(
                        commandParts,
                        stdoutFile,
                        appendStdout
                );

            } else if (command.equals("pwd")) {
                writeOutput(
                        currentDirectory.toString(),
                        stdoutFile,
                        appendStdout
                );

            } else if (command.equals("cd")) {
                if (commandParts.size() >= 2) {
                    changeDirectory(
                            commandParts.get(1),
                            stderrFile
                    );
                }

            } else if (command.equals("type")) {
                if (commandParts.size() >= 2) {
                    handleType(
                            commandParts.get(1),
                            stdoutFile,
                            appendStdout
                    );
                }

            } else {
                runExternalCommand(
                        commandParts,
                        stdoutFile,
                        appendStdout,
                        stderrFile
                );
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

            // Handle characters inside double quotes
            if (insideDoubleQuotes) {
                if (ch == '"') {
                    insideDoubleQuotes = false;
                    argumentStarted = true;

                } else if (ch == '\\') {
                    if (i + 1 < input.length()) {
                        char next = input.charAt(i + 1);

                        // Inside double quotes, \" and \\ are escaped
                        if (next == '"' || next == '\\') {
                            currentArgument.append(next);
                            i++;
                        } else {
                            // Preserve backslash for other characters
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
                // Backslash escapes the next character outside quotes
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

    private static void handleEcho(
            List<String> commandParts,
            String stdoutFile,
            boolean appendStdout
    ) throws IOException {

        String output = "";

        if (commandParts.size() > 1) {
            output = String.join(
                    " ",
                    commandParts.subList(1, commandParts.size())
            );
        }

        writeOutput(output, stdoutFile, appendStdout);
    }

    private static void changeDirectory(
            String directory,
            String stderrFile
    ) throws IOException {

        Path newDirectory;

        if (directory.equals("~")) {
            String home = System.getenv("HOME");

            if (home == null || home.isEmpty()) {
                writeError(
                        "cd: ~: No such file or directory",
                        stderrFile
                );
                return;
            }

            newDirectory = Paths.get(home);

        } else {
            Path requestedPath = Paths.get(directory);

            if (requestedPath.isAbsolute()) {
                newDirectory = requestedPath;
            } else {
                newDirectory =
                        currentDirectory.resolve(requestedPath);
            }
        }

        newDirectory =
                newDirectory.toAbsolutePath().normalize();

        if (Files.isDirectory(newDirectory)) {
            currentDirectory = newDirectory;
        } else {
            writeError(
                    "cd: " + directory
                            + ": No such file or directory",
                    stderrFile
            );
        }
    }

    private static void handleType(
            String command,
            String stdoutFile,
            boolean appendStdout
    ) throws IOException {

        if (isBuiltin(command)) {
            writeOutput(
                    command + " is a shell builtin",
                    stdoutFile,
                    appendStdout
            );
            return;
        }

        String executablePath = findExecutable(command);

        if (executablePath != null) {
            writeOutput(
                    command + " is " + executablePath,
                    stdoutFile,
                    appendStdout
            );
        } else {
            writeOutput(
                    command + ": not found",
                    stdoutFile,
                    appendStdout
            );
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

        if (pathEnvironment == null
                || pathEnvironment.isEmpty()) {
            return null;
        }

        String[] directories =
                pathEnvironment.split(File.pathSeparator);

        for (String directory : directories) {
            File executable = new File(directory, command);

            if (executable.isFile()
                    && executable.canExecute()) {
                return executable.getPath();
            }
        }

        return null;
    }

    private static Path resolvePath(String fileName) {
        Path path = Paths.get(fileName);

        if (path.isAbsolute()) {
            return path.normalize();
        }

        return currentDirectory.resolve(path).normalize();
    }

    private static void truncateFile(
            String fileName
    ) throws IOException {

        Path filePath = resolvePath(fileName);

        Files.writeString(
                filePath,
                "",
                StandardCharsets.UTF_8,
                StandardOpenOption.CREATE,
                StandardOpenOption.TRUNCATE_EXISTING,
                StandardOpenOption.WRITE
        );
    }

    private static void writeOutput(
            String text,
            String stdoutFile,
            boolean appendStdout
    ) throws IOException {

        if (stdoutFile == null) {
            System.out.println(text);
            return;
        }

        Path filePath = resolvePath(stdoutFile);

        if (appendStdout) {
            Files.writeString(
                    filePath,
                    text + System.lineSeparator(),
                    StandardCharsets.UTF_8,
                    StandardOpenOption.CREATE,
                    StandardOpenOption.APPEND,
                    StandardOpenOption.WRITE
            );
        } else {
            Files.writeString(
                    filePath,
                    text + System.lineSeparator(),
                    StandardCharsets.UTF_8,
                    StandardOpenOption.CREATE,
                    StandardOpenOption.TRUNCATE_EXISTING,
                    StandardOpenOption.WRITE
            );
        }
    }

    private static void writeError(
            String text,
            String stderrFile
    ) throws IOException {

        if (stderrFile == null) {
            System.err.println(text);
            return;
        }

        Path filePath = resolvePath(stderrFile);

        Files.writeString(
                filePath,
                text + System.lineSeparator(),
                StandardCharsets.UTF_8,
                StandardOpenOption.CREATE,
                StandardOpenOption.TRUNCATE_EXISTING,
                StandardOpenOption.WRITE
        );
    }

    private static void runExternalCommand(
            List<String> commandParts,
            String stdoutFile,
            boolean appendStdout,
            String stderrFile
    ) throws Exception {

        String programName = commandParts.get(0);

        if (findExecutable(programName) == null) {
            writeError(
                    programName + ": command not found",
                    stderrFile
            );
            return;
        }

        ProcessBuilder processBuilder =
                new ProcessBuilder(commandParts);

        processBuilder.directory(currentDirectory.toFile());

        processBuilder.redirectInput(
                ProcessBuilder.Redirect.INHERIT
        );

        if (stdoutFile != null) {
            File outputFile = resolvePath(stdoutFile).toFile();

            if (appendStdout) {
                processBuilder.redirectOutput(
                        ProcessBuilder.Redirect.appendTo(outputFile)
                );
            } else {
                processBuilder.redirectOutput(
                        ProcessBuilder.Redirect.to(outputFile)
                );
            }
        } else {
            processBuilder.redirectOutput(
                    ProcessBuilder.Redirect.INHERIT
            );
        }

        if (stderrFile != null) {
            processBuilder.redirectError(
                    ProcessBuilder.Redirect.to(
                            resolvePath(stderrFile).toFile()
                    )
            );
        } else {
            processBuilder.redirectError(
                    ProcessBuilder.Redirect.INHERIT
            );
        }

        Process process = processBuilder.start();
        process.waitFor();
    }
}