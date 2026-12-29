import java.io.BufferedInputStream;
import java.io.BufferedOutputStream;
import java.io.File;
import java.io.IOException;
import java.io.InputStream;
import java.io.OutputStream;
import java.net.HttpURLConnection;
import java.net.URI;
import java.nio.file.AtomicMoveNotSupportedException;
import java.nio.file.FileVisitResult;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.Paths;
import java.nio.file.SimpleFileVisitor;
import java.nio.file.StandardCopyOption;
import java.nio.file.attribute.BasicFileAttributes;
import java.nio.file.attribute.PosixFilePermission;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.List;
import java.util.Set;
import java.util.jar.Attributes;
import java.util.jar.JarEntry;
import java.util.jar.JarOutputStream;
import java.util.jar.Manifest;
import java.util.zip.ZipEntry;
import java.util.zip.ZipInputStream;
import java.util.zip.ZipOutputStream;

import javax.tools.JavaCompiler;
import javax.tools.ToolProvider;

public final class Build {
    private static final String[] PLATFORMS = {
            "windows-x64", "windows-x86", "linux-x64", "linux-arm32", "linux-aarch64"
    };

    private Build() {
    }

    public static void main(String[] args) {
        try {
            Path root = Paths.get("").toAbsolutePath().normalize();
            String command = args.length == 0 ? "build" : args[0];
            if ("build".equals(command)) {
                requireArgumentCount(args, 1);
                build(root);
            } else if ("test".equals(command) || "build-tests".equals(command)) {
                requireArgumentCount(args, 1);
                buildAndRunTests(root);
            } else if ("download-jre".equals(command)) {
                if (args.length < 2) {
                    throw new IllegalArgumentException(
                            "Укажите платформы: windows-x64, windows-x86, linux-x64, linux-arm32, linux-aarch64.");
                }
                downloadJres(root, Arrays.copyOfRange(args, 1, args.length));
            } else if ("package".equals(command)) {
                requireArgumentCount(args, 1);
                packageDistributions(root);
            } else {
                throw new IllegalArgumentException(
                        "Неизвестная команда: " + command
                                + ". Доступны build, test, build-tests, download-jre и package.");
            }
        } catch (Exception e) {
            System.err.println("Ошибка: " + e.getMessage());
            System.exit(1);
        }
    }

    private static void requireArgumentCount(String[] args, int count) {
        if (args.length != count) {
            throw new IllegalArgumentException("Лишние аргументы для команды " + args[0] + ".");
        }
    }

    private static void build(Path root) throws IOException {
        Path build = root.resolve("build");
        Path testClasses = build.resolve("test-classes");
        Path organizerClasses = build.resolve("organizer-classes");
        Files.createDirectories(testClasses);
        Files.createDirectories(organizerClasses);

        compile(root, testClasses, "src/main/java/erudith/Main.java",
                "src/main/java/erudith/QuestionPack.java");
        copyResources(root, testClasses);
        createJar(testClasses, build.resolve("erudith-test.jar"), "erudith.Main");

        compile(root, organizerClasses, "src/main/java/erudith/OrganizerMain.java",
                "src/main/java/erudith/QuestionPack.java");
        copyResources(root, organizerClasses);
        createJar(organizerClasses, build.resolve("erudith-organizer.jar"), "erudith.OrganizerMain");

        System.out.println("Built build/erudith-test.jar and build/erudith-organizer.jar");
    }

    private static void buildAndRunTests(Path root) throws IOException {
        Path testClasses = root.resolve("build/test-classes");
        Files.createDirectories(testClasses);

        JavaCompiler compiler = ToolProvider.getSystemJavaCompiler();
        if (compiler == null) {
            throw new IOException("Не найден компилятор javac. Установите JDK 8 или новее.");
        }

        List<String> mainSources = findJavaSources(root.resolve("src/main/java"));
        if (mainSources.isEmpty()) {
            throw new IOException("Не найдены исходники проекта в src/main/java.");
        }
        int compileResult = compileSources(compiler, testClasses, null, mainSources);
        if (compileResult != 0) {
            throw new IOException("Сборка тестов завершилась с кодом " + compileResult + ".");
        }

        List<String> testSources = findJavaSources(root.resolve("src/test/java"));
        if (testSources.isEmpty()) {
            throw new IOException("Не найдены исходники тестов в src/test/java.");
        }
        compileResult = compileSources(compiler, testClasses, testClasses.toString(), testSources);
        if (compileResult != 0) {
            throw new IOException("Сборка тестов завершилась с кодом " + compileResult + ".");
        }

        String javaName = File.separatorChar == '\\' ? "java.exe" : "java";
        Path java = Paths.get(System.getProperty("java.home"), "bin", javaName);
        Process process = new ProcessBuilder(java.toString(), "-cp", testClasses.toString(),
                "erudith.SmokeTest")
                .inheritIO()
                .start();
        try {
            int testResult = process.waitFor();
            if (testResult != 0) {
                throw new IOException("Тесты завершились с кодом " + testResult + ".");
            }
        } catch (InterruptedException e) {
            process.destroy();
            Thread.currentThread().interrupt();
            throw new IOException("Выполнение тестов было прервано.", e);
        }
        System.out.println("Tests built and passed in build/test-classes.");
    }

    private static void compile(Path root, Path output, String... sources) throws IOException {
        JavaCompiler compiler = ToolProvider.getSystemJavaCompiler();
        if (compiler == null) {
            throw new IOException("Не найден компилятор javac. Установите JDK 8 или новее.");
        }
        List<String> arguments = new ArrayList<String>();
        arguments.addAll(Arrays.asList("-encoding", "UTF-8", "-source", "8", "-target", "8",
                "-Xlint:-options", "-sourcepath", root.resolve("src/main/java").toString(),
                "-d", output.toString()));
        for (String source : sources) {
            arguments.add(root.resolve(source).toString());
        }
        int result = compiler.run(null, System.out, System.err, arguments.toArray(new String[arguments.size()]));
        if (result != 0) {
            throw new IOException("Компиляция завершилась с кодом " + result + ".");
        }
    }

    private static List<String> findJavaSources(Path directory) throws IOException {
        final List<String> sources = new ArrayList<String>();
        if (!Files.isDirectory(directory)) {
            return sources;
        }
        Files.walkFileTree(directory, new SimpleFileVisitor<Path>() {
            @Override
            public FileVisitResult visitFile(Path file, BasicFileAttributes attributes) {
                if (file.getFileName().toString().endsWith(".java")) {
                    sources.add(file.toAbsolutePath().toString());
                }
                return FileVisitResult.CONTINUE;
            }
        });
        sources.sort(String::compareTo);
        return sources;
    }

    private static int compileSources(JavaCompiler compiler, Path output, String classPath,
            List<String> sources) {
        List<String> arguments = new ArrayList<String>();
        arguments.addAll(Arrays.asList("-encoding", "UTF-8", "-source", "8", "-target", "8",
                "-Xlint:-options", "-d", output.toString()));
        if (classPath != null) {
            arguments.addAll(Arrays.asList("-cp", classPath));
        }
        arguments.addAll(sources);
        return compiler.run(null, System.out, System.err,
                arguments.toArray(new String[arguments.size()]));
    }

    private static void copyResources(Path root, Path classes) throws IOException {
        Path destination = classes.resolve("resources");
        Files.createDirectories(destination);
        String[] resourceNames = { "department.txt", "school.txt", "welcome.txt" };
        for (String name : resourceNames) {
            Files.copy(root.resolve("resources").resolve(name), destination.resolve(name),
                    StandardCopyOption.REPLACE_EXISTING);
        }
        Files.deleteIfExists(destination.resolve("class"));
    }

    private static void createJar(Path classes, Path jar, String mainClass) throws IOException {
        Manifest manifest = new Manifest();
        manifest.getMainAttributes().put(Attributes.Name.MANIFEST_VERSION, "1.0");
        manifest.getMainAttributes().put(Attributes.Name.MAIN_CLASS, mainClass);
        try (JarOutputStream output = new JarOutputStream(
                new BufferedOutputStream(Files.newOutputStream(jar)), manifest)) {
            Files.walkFileTree(classes, new SimpleFileVisitor<Path>() {
                @Override
                public FileVisitResult visitFile(Path file, BasicFileAttributes attributes) throws IOException {
                    String name = classes.relativize(file).toString().replace('\\', '/');
                    output.putNextEntry(new JarEntry(name));
                    Files.copy(file, output);
                    output.closeEntry();
                    return FileVisitResult.CONTINUE;
                }
            });
        }
    }

    private static void downloadJres(Path root, String[] platforms) throws IOException {
        Path build = root.resolve("build");
        Path jreDirectory = build.resolve("jre");
        Files.createDirectories(jreDirectory);
        Path temporaryDirectory = Files.createTempDirectory(build, "jre-download-");
        try {
            for (String platform : platforms) {
                Platform target = Platform.parse(platform);
                Path destination = jreDirectory.resolve(platform);
                Path executable = target.javaPath(destination);
                if (Files.isRegularFile(executable) && Files.size(executable) > 0) {
                    System.out.println("JRE уже подготовлена: " + destination);
                    continue;
                }
                downloadJre(target, destination, temporaryDirectory);
            }
        } finally {
            deleteTree(temporaryDirectory);
        }
    }

    private static void downloadJre(Platform platform, Path destination, Path temporaryDirectory)
            throws IOException {
        String suffix = platform.windows ? ".zip" : ".tar.gz";
        Path archive = temporaryDirectory.resolve(platform.name + suffix);
        Path extracted = Files.createDirectory(temporaryDirectory.resolve(platform.name + "-extracted"));
        Path runtimeStage = temporaryDirectory.resolve(platform.name + "-runtime");
        String url = "https://api.adoptium.net/v3/binary/latest/8/ga/" + platform.os + "/" + platform.arch
                + "/jre/hotspot/normal/eclipse?project=jdk";

        System.out.println("Загрузка JRE 8 для " + platform.name + "...");
        download(url, archive);
        if (platform.windows) {
            extractZip(archive, extracted);
        } else {
            extractTarGz(archive, extracted);
        }

        Path java = findJava(extracted, platform.javaName);
        if (java == null) {
            throw new IOException("В загруженном архиве не найдена исполняемая JRE для " + platform.name + ".");
        }
        Path runtimeRoot = java.getParent().getParent();
        copyTree(runtimeRoot, runtimeStage);
        if (!platform.windows) {
            ensureExecutable(runtimeStage.resolve("bin/java"));
        }

        deleteTree(destination);
        move(runtimeStage, destination);
        System.out.println("JRE сохранена: " + destination);
    }

    private static void download(String address, Path destination) throws IOException {
        HttpURLConnection connection = (HttpURLConnection) URI.create(address).toURL().openConnection();
        connection.setConnectTimeout(30000);
        connection.setReadTimeout(60000);
        connection.setInstanceFollowRedirects(true);
        try {
            int status = connection.getResponseCode();
            if (status < 200 || status >= 300) {
                throw new IOException("Загрузка завершилась с HTTP " + status + ": " + address);
            }
            try (InputStream input = new BufferedInputStream(connection.getInputStream());
                    OutputStream output = new BufferedOutputStream(Files.newOutputStream(destination))) {
                byte[] buffer = new byte[16384];
                int count;
                while ((count = input.read(buffer)) != -1) {
                    output.write(buffer, 0, count);
                }
            }
        } finally {
            connection.disconnect();
        }
    }

    private static void extractZip(Path archive, Path destination) throws IOException {
        try (ZipInputStream input = new ZipInputStream(
                new BufferedInputStream(Files.newInputStream(archive)))) {
            ZipEntry entry;
            while ((entry = input.getNextEntry()) != null) {
                Path target = destination.resolve(entry.getName()).normalize();
                if (!target.startsWith(destination)) {
                    throw new IOException("Архив содержит недопустимый путь: " + entry.getName());
                }
                if (entry.isDirectory()) {
                    Files.createDirectories(target);
                } else {
                    Path parent = target.getParent();
                    if (parent != null) {
                        Files.createDirectories(parent);
                    }
                    Files.copy(input, target, StandardCopyOption.REPLACE_EXISTING);
                }
                input.closeEntry();
            }
        }
    }

    private static void extractTarGz(Path archive, Path destination) throws IOException {
        Process process = new ProcessBuilder("tar", "-xzf", archive.toAbsolutePath().toString(),
                "-C", destination.toAbsolutePath().toString(),
                "--exclude=*/man/ja", "--exclude=*/lib/*/server/libjsig.so")
                .inheritIO()
                .start();
        try {
            int result = process.waitFor();
            if (result != 0) {
                throw new IOException("Распаковка JRE через tar завершилась с кодом " + result + ".");
            }
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
            throw new IOException("Распаковка JRE была прервана.", e);
        }
    }

    private static Path findJava(Path root, String javaName) throws IOException {
        final Path[] found = { null };
        Files.walkFileTree(root, new SimpleFileVisitor<Path>() {
            @Override
            public FileVisitResult visitFile(Path file, BasicFileAttributes attributes) {
                if (attributes.isRegularFile() && javaName.equals(file.getFileName().toString())) {
                    found[0] = file;
                    return FileVisitResult.TERMINATE;
                }
                return FileVisitResult.CONTINUE;
            }
        });
        return found[0];
    }

    private static void ensureExecutable(Path file) throws IOException {
        Set<PosixFilePermission> permissions = Files.getPosixFilePermissions(file);
        permissions.add(PosixFilePermission.OWNER_EXECUTE);
        permissions.add(PosixFilePermission.GROUP_EXECUTE);
        permissions.add(PosixFilePermission.OTHERS_EXECUTE);
        Files.setPosixFilePermissions(file, permissions);
    }

    private static void packageDistributions(Path root) throws IOException {
        Path questionPack = root.resolve("packaging/questions.pack");
        if (!Files.isRegularFile(questionPack) || Files.size(questionPack) == 0) {
            throw new IOException("Не найден непустой файл packaging/questions.pack. "
                    + "Сохраните туда зашифрованный пакет вопросов перед сборкой.");
        }
        build(root);
        downloadJres(root, PLATFORMS);

        Path staging = Files.createTempDirectory(root.resolve("build"), "package-");
        try {
            Path outputDirectory = root.resolve("dist");
            Files.createDirectories(outputDirectory);
            for (String platform : PLATFORMS) {
                String packageName = "erudith-test-" + platform;
                Path packageDirectory = staging.resolve(packageName);
                Files.createDirectories(packageDirectory.resolve("app"));

                Files.copy(root.resolve("build/erudith-test.jar"),
                        packageDirectory.resolve("app/erudith-test.jar"));
                copyTree(root.resolve("build/jre").resolve(platform), packageDirectory.resolve("runtime"));
                copyTree(root.resolve("packaging"), packageDirectory);
                Files.copy(root.resolve("docs/INSTALL-AND-RUN-TEST.md"),
                        packageDirectory.resolve("README.md"));

                Path archive = outputDirectory.resolve(packageName + ".zip");
                Path archiveTemporary = staging.resolve(packageName + ".zip");
                createZip(staging, packageDirectory, archiveTemporary);
                move(archiveTemporary, archive);
                System.out.println("Создан архив: " + archive);
            }
        } finally {
            deleteTree(staging);
        }
    }

    private static void createZip(Path base, Path directory, Path archive) throws IOException {
        try (ZipOutputStream output = new ZipOutputStream(
                new BufferedOutputStream(Files.newOutputStream(archive)))) {
            String rootName = base.relativize(directory).toString().replace('\\', '/') + "/";
            output.putNextEntry(new ZipEntry(rootName));
            output.closeEntry();
            Files.walkFileTree(directory, new SimpleFileVisitor<Path>() {
                @Override
                public FileVisitResult preVisitDirectory(Path dir, BasicFileAttributes attributes)
                        throws IOException {
                    if (!dir.equals(directory)) {
                        String name = base.relativize(dir).toString().replace('\\', '/') + "/";
                        output.putNextEntry(new ZipEntry(name));
                        output.closeEntry();
                    }
                    return FileVisitResult.CONTINUE;
                }

                @Override
                public FileVisitResult visitFile(Path file, BasicFileAttributes attributes) throws IOException {
                    String name = base.relativize(file).toString().replace('\\', '/');
                    output.putNextEntry(new ZipEntry(name));
                    Files.copy(file, output);
                    output.closeEntry();
                    return FileVisitResult.CONTINUE;
                }
            });
        }
    }

    private static void copyTree(Path source, Path destination) throws IOException {
        if (!Files.isDirectory(source)) {
            throw new IOException("Не найдена директория: " + source);
        }
        Files.walkFileTree(source, new SimpleFileVisitor<Path>() {
            @Override
            public FileVisitResult preVisitDirectory(Path directory, BasicFileAttributes attributes)
                    throws IOException {
                Files.createDirectories(destination.resolve(source.relativize(directory)));
                return FileVisitResult.CONTINUE;
            }

            @Override
            public FileVisitResult visitFile(Path file, BasicFileAttributes attributes) throws IOException {
                Path target = destination.resolve(source.relativize(file));
                Files.copy(file, target, StandardCopyOption.REPLACE_EXISTING,
                        StandardCopyOption.COPY_ATTRIBUTES);
                return FileVisitResult.CONTINUE;
            }
        });
    }

    private static void move(Path source, Path destination) throws IOException {
        try {
            Files.move(source, destination, StandardCopyOption.REPLACE_EXISTING,
                    StandardCopyOption.ATOMIC_MOVE);
        } catch (AtomicMoveNotSupportedException e) {
            Files.move(source, destination, StandardCopyOption.REPLACE_EXISTING);
        }
    }

    private static void deleteTree(Path root) throws IOException {
        if (!Files.exists(root)) {
            return;
        }
        Files.walkFileTree(root, new SimpleFileVisitor<Path>() {
            @Override
            public FileVisitResult visitFile(Path file, BasicFileAttributes attributes) throws IOException {
                if (!file.toFile().setWritable(true)) {
                    throw new IOException("Не удалось снять атрибут «только чтение» перед удалением: " + file);
                }
                Files.delete(file);
                return FileVisitResult.CONTINUE;
            }

            @Override
            public FileVisitResult postVisitDirectory(Path directory, IOException error) throws IOException {
                if (error != null) {
                    throw error;
                }
                Files.delete(directory);
                return FileVisitResult.CONTINUE;
            }
        });
    }

    private static final class Platform {
        private final String name;
        private final String os;
        private final String arch;
        private final boolean windows;
        private final String javaName;

        private Platform(String name, String os, String arch, boolean windows, String javaName) {
            this.name = name;
            this.os = os;
            this.arch = arch;
            this.windows = windows;
            this.javaName = javaName;
        }

        private Path javaPath(Path runtime) {
            return runtime.resolve("bin").resolve(javaName);
        }

        private static Platform parse(String name) {
            if ("windows-x64".equals(name)) {
                return new Platform(name, "windows", "x64", true, "java.exe");
            } else if ("windows-x86".equals(name)) {
                return new Platform(name, "windows", "x32", true, "java.exe");
            } else if ("linux-x64".equals(name)) {
                return new Platform(name, "linux", "x64", false, "java");
            } else if ("linux-arm32".equals(name)) {
                return new Platform(name, "linux", "arm", false, "java");
            } else if ("linux-aarch64".equals(name)) {
                return new Platform(name, "linux", "aarch64", false, "java");
            }
            throw new IllegalArgumentException("Неподдерживаемая платформа: " + name
                    + ". Доступно: " + String.join(", ", PLATFORMS) + ".");
        }
    }
}
