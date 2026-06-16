import java.io.BufferedReader;
import java.io.File;
import java.io.IOException;
import java.io.InputStreamReader;
import java.io.OutputStream;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.Paths;
import java.nio.file.StandardOpenOption;
import java.util.ArrayList;
import java.util.List;
import java.util.concurrent.TimeUnit;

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

            int pipeIndex = commandParts.indexOf("|");

            if (pipeIndex >= 0) {
                runTwoCommandPipeline(
                        commandParts,
                        pipeIndex,
                        stdoutFile,
                        appendStdout,
                        stderrFile,
                        appendStderr
                );

                continue;
            }

            String command = commandParts.get(0);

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

    private static void runTwoCommandPipeline(
            List<String> commandParts,
            int pipeIndex,
            String stdoutFile,
            boolean appendStdout,
            String stderrFile,
            boolean appendStderr
    ) throws Exception {

        if (pipeIndex == 0
                || pipeIndex == commandParts.size() - 1) {
            return;
        }

        List<String> firstCommand = new ArrayList<>(
                commandParts.subList(0, pipeIndex)
        );

        List<String> secondCommand = new ArrayList<>(
                commandParts.subList(
                        pipeIndex + 1,
                        commandParts.size()
                )
        );

        String firstProgram = firstCommand.get(0);
        String secondProgram = secondCommand.get(0);

        boolean firstIsBuiltin = isBuiltin(firstProgram);
        boolean secondIsBuiltin = isBuiltin(secondProgram);

        if (!firstIsBuiltin
                && findExecutable(firstProgram) == null) {

            writeError(
                    firstProgram + ": command not found",
                    stderrFile,
                    appendStderr
            );
            return;
        }

        if (!secondIsBuiltin
                && findExecutable(secondProgram) == null) {

            writeError(
                    secondProgram + ": command not found",
                    stderrFile,
                    appendStderr
            );
            return;
        }

        if (!firstIsBuiltin && !secondIsBuiltin) {
            runExternalToExternalPipeline(
                    firstCommand,
                    secondCommand,
                    stdoutFile,
                    appendStdout,
                    stderrFile,
                    appendStderr
            );

        } else if (firstIsBuiltin && !secondIsBuiltin) {
            runBuiltinToExternalPipeline(
                    firstCommand,
                    secondCommand,
                    stdoutFile,
                    appendStdout,
                    stderrFile,
                    appendStderr
            );

        } else if (!firstIsBuiltin) {
            runExternalToBuiltinPipeline(
                    firstCommand,
                    secondCommand,
                    stdoutFile,
                    appendStdout,
                    stderrFile,
                    appendStderr
            );

        } else {
            runBuiltinToBuiltinPipeline(
                    firstCommand,
                    secondCommand,
                    stdoutFile,
                    appendStdout,
                    stderrFile,
                    appendStderr
            );
        }
    }

    private static void runExternalToExternalPipeline(
            List<String> firstCommand,
            List<String> secondCommand,
            String stdoutFile,
            boolean appendStdout,
            String stderrFile,
            boolean appendStderr
    ) throws Exception {

        ProcessBuilder firstBuilder =
                new ProcessBuilder(firstCommand);

        ProcessBuilder secondBuilder =
                new ProcessBuilder(secondCommand);

        firstBuilder.directory(currentDirectory.toFile());
        secondBuilder.directory(currentDirectory.toFile());

        firstBuilder.redirectInput(
                ProcessBuilder.Redirect.INHERIT
        );

        firstBuilder.redirectError(
                ProcessBuilder.Redirect.INHERIT
        );

        configureProcessOutput(
                secondBuilder,
                stdoutFile,
                appendStdout
        );

        configureProcessError(
                secondBuilder,
                stderrFile,
                appendStderr
        );

        List<Process> processes =
                ProcessBuilder.startPipeline(
                        List.of(firstBuilder, secondBuilder)
                );

        Process firstProcess = processes.get(0);
        Process secondProcess = processes.get(1);

        secondProcess.waitFor();

        if (firstProcess.isAlive()) {
            firstProcess.destroy();

            if (!firstProcess.waitFor(
                    100,
                    TimeUnit.MILLISECONDS
            )) {
                firstProcess.destroyForcibly();
            }
        }

        firstProcess.waitFor();
    }

    private static void runBuiltinToExternalPipeline(
            List<String> firstCommand,
            List<String> secondCommand,
            String stdoutFile,
            boolean appendStdout,
            String stderrFile,
            boolean appendStderr
    ) throws Exception {

        ProcessBuilder secondBuilder =
                new ProcessBuilder(secondCommand);

        secondBuilder.directory(currentDirectory.toFile());

        configureProcessOutput(
                secondBuilder,
                stdoutFile,
                appendStdout
        );

        configureProcessError(
                secondBuilder,
                stderrFile,
                appendStderr
        );

        Process secondProcess = secondBuilder.start();

        String builtinOutput =
                getBuiltinPipelineOutput(firstCommand);

        try (OutputStream processInput =
                     secondProcess.getOutputStream()) {

            if (builtinOutput != null) {
                processInput.write(
                        (
                                builtinOutput
                                        + System.lineSeparator()
                        ).getBytes(StandardCharsets.UTF_8)
                );

                processInput.flush();
            }
        }

        secondProcess.waitFor();
    }

    private static void runExternalToBuiltinPipeline(
            List<String> firstCommand,
            List<String> secondCommand,
            String stdoutFile,
            boolean appendStdout,
            String stderrFile,
            boolean appendStderr
    ) throws Exception {

        ProcessBuilder firstBuilder =
                new ProcessBuilder(firstCommand);

        firstBuilder.directory(currentDirectory.toFile());

        firstBuilder.redirectInput(
                ProcessBuilder.Redirect.INHERIT
        );

        firstBuilder.redirectError(
                ProcessBuilder.Redirect.INHERIT
        );

        Process firstProcess = firstBuilder.start();

        /*
         * The builtin does not consume stdin, so discard the
         * first command's output instead of printing it.
         */
        Thread drainThread = new Thread(() -> {
            try {
                firstProcess
                        .getInputStream()
                        .transferTo(OutputStream.nullOutputStream());
            } catch (IOException ignored) {
                // The process may be destroyed after the builtin finishes.
            }
        });

        drainThread.setDaemon(true);
        drainThread.start();

        if (stderrFile != null) {
            if (appendStderr) {
                ensureFileExists(stderrFile);
            } else {
                truncateFile(stderrFile);
            }
        }

        String builtinOutput =
                getBuiltinPipelineOutput(secondCommand);

        if (builtinOutput != null) {
            writeOutput(
                    builtinOutput,
                    stdoutFile,
                    appendStdout
            );
        } else if (stdoutFile != null) {
            if (appendStdout) {
                ensureFileExists(stdoutFile);
            } else {
                truncateFile(stdoutFile);
            }
        }

        /*
         * Commands such as ls normally finish quickly.
         * A long-running upstream command must be stopped because
         * the builtin has already completed.
         */
        if (!firstProcess.waitFor(
                100,
                TimeUnit.MILLISECONDS
        )) {
            firstProcess.destroy();

            if (!firstProcess.waitFor(
                    100,
                    TimeUnit.MILLISECONDS
            )) {
                firstProcess.destroyForcibly();
            }
        }

        drainThread.join(200);
    }

    private static void runBuiltinToBuiltinPipeline(
            List<String> firstCommand,
            List<String> secondCommand,
            String stdoutFile,
            boolean appendStdout,
            String stderrFile,
            boolean appendStderr
    ) throws IOException {

        /*
         * Run the first builtin logically, but its output is
         * connected to the second builtin's stdin. The builtins
         * used in this challenge do not read stdin, so only the
         * second builtin's output is displayed.
         */
        getBuiltinPipelineOutput(firstCommand);

        if (stderrFile != null) {
            if (appendStderr) {
                ensureFileExists(stderrFile);
            } else {
                truncateFile(stderrFile);
            }
        }

        String builtinOutput =
                getBuiltinPipelineOutput(secondCommand);

        if (builtinOutput != null) {
            writeOutput(
                    builtinOutput,
                    stdoutFile,
                    appendStdout
            );
        } else if (stdoutFile != null) {
            if (appendStdout) {
                ensureFileExists(stdoutFile);
            } else {
                truncateFile(stdoutFile);
            }
        }
    }

    private static String getBuiltinPipelineOutput(
            List<String> commandParts
    ) {

        if (commandParts.isEmpty()) {
            return null;
        }

        String command = commandParts.get(0);

        if (command.equals("echo")) {
            if (commandParts.size() == 1) {
                return "";
            }

            return String.join(
                    " ",
                    commandParts.subList(
                            1,
                            commandParts.size()
                    )
            );
        }

        if (command.equals("pwd")) {
            return currentDirectory.toString();
        }

        if (command.equals("type")) {
            if (commandParts.size() < 2) {
                return null;
            }

            String target = commandParts.get(1);

            if (isBuiltin(target)) {
                return target + " is a shell builtin";
            }

            String executablePath =
                    findExecutable(target);

            if (executablePath != null) {
                return target + " is " + executablePath;
            }

            return target + ": not found";
        }

        if (command.equals("jobs")) {
            return buildJobsOutputForPipeline();
        }

        /*
         * exit and cd produce no pipeline output here.
         */
        return null;
    }

    private static String buildJobsOutputForPipeline() {
        if (jobs.isEmpty()) {
            return null;
        }

        Job currentJob =
                jobs.get(jobs.size() - 1);

        Job previousJob = jobs.size() >= 2
                ? jobs.get(jobs.size() - 2)
                : null;

        List<Job> jobsToDisplay =
                new ArrayList<>(jobs);

        jobsToDisplay.sort(
                (first, second) ->
                        Integer.compare(
                                first.jobNumber,
                                second.jobNumber
                        )
        );

        StringBuilder output = new StringBuilder();

        for (int i = 0; i < jobsToDisplay.size(); i++) {
            Job job = jobsToDisplay.get(i);

            String marker =
                    getJobMarker(
                            job,
                            currentJob,
                            previousJob
                    );

            boolean finished =
                    hasProcessFinished(job.process);

            String status =
                    finished ? "Done" : "Running";

            String displayedCommand = finished
                    ? removeTrailingAmpersand(job.command)
                    : job.command;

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

        return output.toString();
    }

    private static void configureProcessOutput(
            ProcessBuilder builder,
            String stdoutFile,
            boolean appendStdout
    ) {

        if (stdoutFile == null) {
            builder.redirectOutput(
                    ProcessBuilder.Redirect.INHERIT
            );
            return;
        }

        File outputFile =
                resolvePath(stdoutFile).toFile();

        if (appendStdout) {
            builder.redirectOutput(
                    ProcessBuilder.Redirect.appendTo(
                            outputFile
                    )
            );
        } else {
            builder.redirectOutput(
                    ProcessBuilder.Redirect.to(
                            outputFile
                    )
            );
        }
    }

    private static void configureProcessError(
            ProcessBuilder builder,
            String stderrFile,
            boolean appendStderr
    ) {

        if (stderrFile == null) {
            builder.redirectError(
                    ProcessBuilder.Redirect.INHERIT
            );
            return;
        }

        File errorFile =
                resolvePath(stderrFile).toFile();

        if (appendStderr) {
            builder.redirectError(
                    ProcessBuilder.Redirect.appendTo(
                            errorFile
                    )
            );
        } else {
            builder.redirectError(
                    ProcessBuilder.Redirect.to(
                            errorFile
                    )
            );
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

            if (insideSingleQuotes) {
                if (ch == '\'') {
                    insideSingleQuotes = false;
                } else {
                    currentArgument.append(ch);
                }

                argumentStarted = true;
                continue;
            }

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

            if (ch == '\'') {
                insideSingleQuotes = true;
                argumentStarted = true;

            } else if (ch == '"') {
                insideDoubleQuotes = true;
                argumentStarted = true;

            } else if (ch == '\\') {
                if (i + 1 < input.length()) {
                    currentArgument.append(
                            input.charAt(i + 1)
                    );
                    i++;
                } else {
                    currentArgument.append('\\');
                }

                argumentStarted = true;

            } else if (Character.isWhitespace(ch)) {
                if (argumentStarted) {
                    arguments.add(
                            currentArgument.toString()
                    );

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
                    commandParts.subList(
                            1,
                            commandParts.size()
                    )
            );
        }

        writeOutput(
                output,
                stdoutFile,
                appendStdout
        );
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

        Job currentJob =
                jobs.get(jobs.size() - 1);

        Job previousJob = jobs.size() >= 2
                ? jobs.get(jobs.size() - 2)
                : null;

        List<Job> jobsToDisplay =
                new ArrayList<>(jobs);

        jobsToDisplay.sort(
                (first, second) ->
                        Integer.compare(
                                first.jobNumber,
                                second.jobNumber
                        )
        );

        StringBuilder output = new StringBuilder();
        List<Job> completedJobs = new ArrayList<>();

        for (int i = 0;
             i < jobsToDisplay.size();
             i++) {

            Job job = jobsToDisplay.get(i);

            String marker =
                    getJobMarker(
                            job,
                            currentJob,
                            previousJob
                    );

            boolean finished =
                    hasProcessFinished(job.process);

            String status;
            String displayedCommand;

            if (!finished) {
                status = "Running";
                displayedCommand = job.command;
            } else {
                status = "Done";
                displayedCommand =
                        removeTrailingAmpersand(
                                job.command
                        );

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
                output.append(
                        System.lineSeparator()
                );
            }
        }

        writeOutput(
                output.toString(),
                stdoutFile,
                appendStdout
        );

        jobs.removeAll(completedJobs);
    }

    private static void reapCompletedJobsBeforePrompt() {
        if (jobs.isEmpty()) {
            return;
        }

        Job currentJob =
                jobs.get(jobs.size() - 1);

        Job previousJob = jobs.size() >= 2
                ? jobs.get(jobs.size() - 2)
                : null;

        List<Job> jobsToCheck =
                new ArrayList<>(jobs);

        jobsToCheck.sort(
                (first, second) ->
                        Integer.compare(
                                first.jobNumber,
                                second.jobNumber
                        )
        );

        List<Job> completedJobs = new ArrayList<>();

        for (Job job : jobsToCheck) {
            if (hasProcessFinished(job.process)) {
                String marker =
                        getJobMarker(
                                job,
                                currentJob,
                                previousJob
                        );

                reapProcess(job.process);

                String displayedCommand =
                        removeTrailingAmpersand(
                                job.command
                        );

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

        jobs.removeAll(completedJobs);
    }

    private static boolean hasProcessFinished(
            Process process
    ) {
        if (!process.isAlive()) {
            return true;
        }

        try {
            return process.waitFor(
                    100,
                    TimeUnit.MILLISECONDS
            );
        } catch (InterruptedException exception) {
            Thread.currentThread().interrupt();
            return false;
        }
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

    private static int getSmallestAvailableJobNumber() {
        int candidate = 1;

        while (true) {
            boolean used = false;

            for (Job job : jobs) {
                if (job.jobNumber == candidate) {
                    used = true;
                    break;
                }
            }

            if (!used) {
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
        return command.replaceFirst(
                "\\s*&\\s*$",
                ""
        );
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
            Path requestedPath =
                    Paths.get(directory);

            if (requestedPath.isAbsolute()) {
                newDirectory = requestedPath;
            } else {
                newDirectory =
                        currentDirectory.resolve(
                                requestedPath
                        );
            }
        }

        newDirectory =
                newDirectory
                        .toAbsolutePath()
                        .normalize();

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

        String executablePath =
                findExecutable(command);

        if (executablePath != null) {
            writeOutput(
                    command + " is "
                            + executablePath,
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

    private static boolean isBuiltin(
            String command
    ) {
        return command.equals("echo")
                || command.equals("exit")
                || command.equals("type")
                || command.equals("pwd")
                || command.equals("cd")
                || command.equals("jobs");
    }

    private static String findExecutable(
            String command
    ) {
        String pathEnvironment =
                System.getenv("PATH");

        if (pathEnvironment == null
                || pathEnvironment.isEmpty()) {
            return null;
        }

        String[] directories =
                pathEnvironment.split(
                        File.pathSeparator
                );

        for (String directory : directories) {
            File executable =
                    new File(
                            directory,
                            command
                    );

            if (executable.isFile()
                    && executable.canExecute()) {
                return executable.getPath();
            }
        }

        return null;
    }

    private static Path resolvePath(
            String fileName
    ) {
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

        Path filePath =
                resolvePath(fileName);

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

        Path filePath =
                resolvePath(fileName);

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

        Path filePath =
                resolvePath(stdoutFile);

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

        Path filePath =
                resolvePath(stderrFile);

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

        String programName =
                commandParts.get(0);

        if (findExecutable(programName) == null) {
            writeError(
                    programName
                            + ": command not found",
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

        configureProcessOutput(
                processBuilder,
                stdoutFile,
                appendStdout
        );

        configureProcessError(
                processBuilder,
                stderrFile,
                appendStderr
        );

        Process process =
                processBuilder.start();

        if (runInBackground) {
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