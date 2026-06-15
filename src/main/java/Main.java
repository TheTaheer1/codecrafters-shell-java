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

    private static final List<Job> jobs = new ArrayList<>();

    private static class Job {
        private final int jobNumber;
        private final Process process;
        private final String command;

        Job(int jobNumber, Process process, String command) {
            this.jobNumber = jobNumber;
            this.process = process;
            this.command = command;
        }
    }

    public static void main(String[] args) throws Exception {
        BufferedReader reader =
                new BufferedReader(new InputStreamReader(System.in));

        while (true) {
            /*
             * Before showing a new prompt, display and remove
             * any background jobs that have completed.
             */
            reapCompletedJobsBeforePrompt();

            System.out.print("$ ");
            System.out.flush();

            String input = reader.readLine();

            if (input == null) {
                break;
            }

            String originalCommand = input.trim();

            List<String> commandParts = parseCommandLine(input);

            if (commandParts.isEmpty()) {
                continue;
            }

            String stdoutFile = null;
            String stderrFile = null;

            boolean appendStdout = false;
            boolean appendStderr = false;

            List<String> actualCommandParts = new ArrayList<>();

            /*
             * Find and remove redirection operators.
             */
            for (int i = 0; i < commandParts.size(); i++) {
                String token = commandParts.get(i);

                if (token.equals(">") || token.equals("1>")) {
                    if (i + 1 < commandParts.size()) {
                        stdoutFile = commandParts.get(++i);
                        appendStdout = false;
                    }

                } else if (token.equals(">>")
                        || token.equals("1>>")) {

                    if (i + 1 < commandParts.size()) {
                        stdoutFile = commandParts.get(++i);
                        appendStdout = true;
                    }

                } else if (token.equals("2>")) {
                    if (i + 1 < commandParts.size()) {
                        stderrFile = commandParts.get(++i);
                        appendStderr = false;
                    }

                } else if (token.equals("2>>")) {
                    if (i + 1 < commandParts.size()) {
                        stderrFile = commandParts.get(++i);
                        appendStderr = true;
                    }

                } else {
                    actualCommandParts.add(token);
                }
            }

            commandParts = actualCommandParts;

            /*
             * A final & means background execution.
             */
            boolean runInBackground = false;

            if (!commandParts.isEmpty()
                    && commandParts
                    .get(commandParts.size() - 1)
                    .equals("&")) {

                runInBackground = true;
                commandParts.remove(commandParts.size() - 1);
            }

            if (commandParts.isEmpty()) {
                continue;
            }

            String command = commandParts.get(0);

            /*
             * Builtins run inside the Java process, so handle
             * stderr redirection manually.
             */
            if (isBuiltin(command) && stderrFile != null) {
                if (appendStderr) {
                    ensureFileExists(stderrFile);
                } else {
                    truncateFile(stderrFile);
                }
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
                            stderrFile,
                            appendStderr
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

            } else if (command.equals("jobs")) {
                handleJobs(
                        stdoutFile,
                        appendStdout
                );

            } else {
                runExternalCommand(
                        commandParts,
                        stdoutFile,
                        appendStdout,
                        stderrFile,
                        appendStderr,
                        runInBackground,
                        originalCommand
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

            /*
             * Inside single quotes, everything is literal.
             */
            if (insideSingleQuotes) {
                if (ch == '\'') {
                    insideSingleQuotes = false;
                } else {
                    currentArgument.append(ch);
                }

                argumentStarted = true;
                continue;
            }

            /*
             * Handle double quotes.
             */
            if (insideDoubleQuotes) {
                if (ch == '"') {
                    insideDoubleQuotes = false;
                    argumentStarted = true;

                } else if (ch == '\\') {
                    if (i + 1 < input.length()) {
                        char next = input.charAt(i + 1);

                        if (next == '"' || next == '\\') {
                            currentArgument.append(next);
                            i++;
                        } else {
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

            /*
             * Outside quotes.
             */
            if (ch == '\'') {
                insideSingleQuotes = true;
                argumentStarted = true;

            } else if (ch == '"') {
                insideDoubleQuotes = true;
                argumentStarted = true;

            } else if (ch == '\\') {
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

    private static void handleJobs(
            String stdoutFile,
            boolean appendStdout
    ) throws IOException {

        if (jobs.isEmpty()) {
            if (stdoutFile != null) {
                if (appendStdout) {
                    ensureFileExists(stdoutFile);
                } else {
                    truncateFile(stdoutFile);
                }
            }

            return;
        }

        Job currentJob = jobs.get(jobs.size() - 1);

        Job previousJob = jobs.size() >= 2
                ? jobs.get(jobs.size() - 2)
                : null;

        /*
         * Display jobs in numerical order, even when a recycled
         * number was assigned to a newly started job.
         */
        List<Job> jobsToDisplay = new ArrayList<>(jobs);

        jobsToDisplay.sort(
                (first, second) ->
                        Integer.compare(
                                first.jobNumber,
                                second.jobNumber
                        )
        );

        StringBuilder output = new StringBuilder();
        List<Job> completedJobs = new ArrayList<>();

        for (int i = 0; i < jobsToDisplay.size(); i++) {
            Job job = jobsToDisplay.get(i);

            String marker =
                    getJobMarker(job, currentJob, previousJob);

            boolean running = job.process.isAlive();

            String status;
            String displayedCommand;

            if (running) {
                status = "Running";
                displayedCommand = job.command;
            } else {
                status = "Done";
                displayedCommand =
                        removeTrailingAmpersand(job.command);

                reapProcess(job.process);
                completedJobs.add(job);
            }

            output.append(
                    String.format(
                            "[%d]%s  %-24s%s",
                            job.jobNumber,
                            marker,
                            status,
                            displayedCommand
                    )
            );

            if (i < jobsToDisplay.size() - 1) {
                output.append(System.lineSeparator());
            }
        }

        writeOutput(
                output.toString(),
                stdoutFile,
                appendStdout
        );

        /*
         * Completed jobs are displayed once, then removed.
         * Their job numbers can now be reused.
         */
        jobs.removeAll(completedJobs);
    }

    private static void reapCompletedJobsBeforePrompt() {
        if (jobs.isEmpty()) {
            return;
        }

        Job currentJob = jobs.get(jobs.size() - 1);

        Job previousJob = jobs.size() >= 2
                ? jobs.get(jobs.size() - 2)
                : null;

        List<Job> jobsToCheck = new ArrayList<>(jobs);

        jobsToCheck.sort(
                (first, second) ->
                        Integer.compare(
                                first.jobNumber,
                                second.jobNumber
                        )
        );

        List<Job> completedJobs = new ArrayList<>();

        for (Job job : jobsToCheck) {
            if (!job.process.isAlive()) {
                String marker =
                        getJobMarker(
                                job,
                                currentJob,
                                previousJob
                        );

                reapProcess(job.process);

                String displayedCommand =
                        removeTrailingAmpersand(job.command);

                System.out.printf(
                        "[%d]%s  %-24s%s%n",
                        job.jobNumber,
                        marker,
                        "Done",
                        displayedCommand
                );

                completedJobs.add(job);
            }
        }

        /*
         * Removing completed jobs makes their job numbers
         * available for reuse.
         */
        jobs.removeAll(completedJobs);
    }

    private static String getJobMarker(
            Job job,
            Job currentJob,
            Job previousJob
    ) {
        if (job == currentJob) {
            return "+";
        }

        if (job == previousJob) {
            return "-";
        }

        return " ";
    }

    /*
     * Find the smallest positive integer that is not currently
     * used by a job.
     *
     * Example:
     * Existing jobs: 1 and 3
     * Returned number: 2
     */
    private static int getSmallestAvailableJobNumber() {
        int candidate = 1;

        while (true) {
            boolean alreadyUsed = false;

            for (Job job : jobs) {
                if (job.jobNumber == candidate) {
                    alreadyUsed = true;
                    break;
                }
            }

            if (!alreadyUsed) {
                return candidate;
            }

            candidate++;
        }
    }

    private static void reapProcess(Process process) {
        try {
            process.waitFor();
        } catch (InterruptedException exception) {
            Thread.currentThread().interrupt();
        }
    }

    private static String removeTrailingAmpersand(
            String command
    ) {
        return command.replaceFirst("\\s*&\\s*$", "");
    }

    private static void changeDirectory(
            String directory,
            String stderrFile,
            boolean appendStderr
    ) throws IOException {

        Path newDirectory;

        if (directory.equals("~")) {
            String home = System.getenv("HOME");

            if (home == null || home.isEmpty()) {
                writeError(
                        "cd: ~: No such file or directory",
                        stderrFile,
                        appendStderr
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
                    stderrFile,
                    appendStderr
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
                || command.equals("cd")
                || command.equals("jobs");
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
            File executable =
                    new File(directory, command);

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

        return currentDirectory
                .resolve(path)
                .normalize();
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

    private static void ensureFileExists(
            String fileName
    ) throws IOException {

        Path filePath = resolvePath(fileName);

        if (!Files.exists(filePath)) {
            Files.createFile(filePath);
        }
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
            String stderrFile,
            boolean appendStderr
    ) throws IOException {

        if (stderrFile == null) {
            System.err.println(text);
            return;
        }

        Path filePath = resolvePath(stderrFile);

        if (appendStderr) {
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

    private static void runExternalCommand(
            List<String> commandParts,
            String stdoutFile,
            boolean appendStdout,
            String stderrFile,
            boolean appendStderr,
            boolean runInBackground,
            String originalCommand
    ) throws Exception {

        String programName = commandParts.get(0);

        if (findExecutable(programName) == null) {
            writeError(
                    programName + ": command not found",
                    stderrFile,
                    appendStderr
            );
            return;
        }

        ProcessBuilder processBuilder =
                new ProcessBuilder(commandParts);

        processBuilder.directory(
                currentDirectory.toFile()
        );

        processBuilder.redirectInput(
                ProcessBuilder.Redirect.INHERIT
        );

        /*
         * Standard output handling.
         */
        if (stdoutFile != null) {
            File outputFile =
                    resolvePath(stdoutFile).toFile();

            if (appendStdout) {
                processBuilder.redirectOutput(
                        ProcessBuilder.Redirect.appendTo(
                                outputFile
                        )
                );
            } else {
                processBuilder.redirectOutput(
                        ProcessBuilder.Redirect.to(
                                outputFile
                        )
                );
            }
        } else {
            processBuilder.redirectOutput(
                    ProcessBuilder.Redirect.INHERIT
            );
        }

        /*
         * Standard error handling.
         */
        if (stderrFile != null) {
            File errorFile =
                    resolvePath(stderrFile).toFile();

            if (appendStderr) {
                processBuilder.redirectError(
                        ProcessBuilder.Redirect.appendTo(
                                errorFile
                        )
                );
            } else {
                processBuilder.redirectError(
                        ProcessBuilder.Redirect.to(
                                errorFile
                        )
                );
            }
        } else {
            processBuilder.redirectError(
                    ProcessBuilder.Redirect.INHERIT
            );
        }

        Process process = processBuilder.start();

        if (runInBackground) {
            /*
             * Recycle the smallest currently unused job number.
             */
            int jobNumber =
                    getSmallestAvailableJobNumber();

            jobs.add(
                    new Job(
                            jobNumber,
                            process,
                            originalCommand
                    )
            );

            System.out.println(
                    "[" + jobNumber + "] "
                            + process.pid()
            );

        } else {
            process.waitFor();
        }
    }
}