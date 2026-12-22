package erudith;

import javax.swing.*;
import javax.swing.filechooser.FileNameExtensionFilter;
import java.awt.BorderLayout;
import java.awt.Dialog;
import java.awt.FlowLayout;
import java.awt.Frame;
import java.awt.GridBagConstraints;
import java.awt.GridBagLayout;
import java.awt.Insets;
import java.io.File;
import java.io.IOException;
import java.net.URISyntaxException;
import java.nio.file.InvalidPathException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.Paths;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.List;
import java.util.Map;

public final class OrganizerMain {
    private static final String[] QUESTION_CATEGORIES = { "Младшая", "Средняя", "Старшая" };

    private OrganizerMain() {
    }

    public static void main(String[] args) {
        try {
            if (args.length > 0) {
                if ("--encrypt".equals(args[0]) && args.length == 5) {
                    char[] password = requestPassword("Пароль для шифрования пакета");
                    if (password == null) {
                        throw new IllegalStateException("Ввод пароля отменен.");
                    }
                    QuestionPackBuilder.encrypt(Paths.get(args[1]), Paths.get(args[2]), Paths.get(args[3]),
                            Paths.get(args[4]), password);
                    System.out.println("Зашифрованный пакет сохранен: " + args[4]);
                    return;
                }
                if ("--validate-questions".equals(args[0]) && args.length == 4) {
                    Map<Category, Integer> counts = QuestionPackBuilder.validateSources(
                            Paths.get(args[1]), Paths.get(args[2]), Paths.get(args[3]));
                    for (Category category : Category.values()) {
                        System.out.println(category.label + " категория: " + counts.get(category) + " вопросов");
                    }
                    return;
                }
                throw new IllegalArgumentException("Использование: без параметров — сбор результатов; "
                        + "--validate-questions <младшая.txt> <средняя.txt> <старшая.txt>; "
                        + "--encrypt <младшая.txt> <средняя.txt> <старшая.txt> <пакет>");
            }
            SwingUtilities.invokeLater(new Runnable() {
                @Override
                public void run() {
                    openOrganizer();
                }
            });
        } catch (Exception e) {
            System.err.println("Ошибка: " + e.getMessage());
            System.exit(1);
        }
    }

    private static void openOrganizer() {
        JFrame frame = new JFrame("Организатор олимпиады «Эрудит»");
        frame.setDefaultCloseOperation(WindowConstants.EXIT_ON_CLOSE);

        JTabbedPane tabs = new JTabbedPane();
        tabs.addTab("Подготовка вопросов", createQuestionPanel());

        JPanel resultsPanel = new JPanel(new BorderLayout(12, 12));
        resultsPanel.setBorder(BorderFactory.createEmptyBorder(20, 20, 20, 20));
        resultsPanel.add(new JLabel("<html>Выберите зашифрованные файлы результатов, введите пароль "
                + "и укажите папку для CSV-экспорта.</html>"), BorderLayout.CENTER);
        JButton collectButton = new JButton("Собрать результаты");
        collectButton.addActionListener(event -> openCollector());
        JPanel collectControls = new JPanel(new FlowLayout(FlowLayout.RIGHT));
        collectControls.add(collectButton);
        resultsPanel.add(collectControls, BorderLayout.SOUTH);
        tabs.addTab("Сбор результатов", resultsPanel);

        frame.add(tabs);
        frame.setSize(760, 380);
        frame.setLocationRelativeTo(null);
        frame.setVisible(true);
    }

    private static JPanel createQuestionPanel() {
        JPanel panel = new JPanel(new GridBagLayout());
        panel.setBorder(BorderFactory.createEmptyBorder(16, 16, 16, 16));
        GridBagConstraints constraints = new GridBagConstraints();
        constraints.insets = new Insets(5, 5, 5, 5);
        constraints.fill = GridBagConstraints.HORIZONTAL;

        final JTextField[] sourceFields = new JTextField[QUESTION_CATEGORIES.length];
        for (int i = 0; i < QUESTION_CATEGORIES.length; i++) {
            final JTextField pathField = new JTextField();
            sourceFields[i] = pathField;
            constraints.gridx = 0;
            constraints.gridy = i;
            constraints.weightx = 0;
            panel.add(new JLabel(QUESTION_CATEGORIES[i] + " категория:"), constraints);
            constraints.gridx = 1;
            constraints.weightx = 1;
            panel.add(pathField, constraints);
            constraints.gridx = 2;
            constraints.weightx = 0;
            JButton browseButton = new JButton("Обзор...");
            browseButton.addActionListener(event -> chooseSourceFile(pathField));
            panel.add(browseButton, constraints);
        }

        final JTextArea status = new JTextArea(5, 50);
        status.setEditable(false);
        status.setLineWrap(true);
        status.setWrapStyleWord(true);
        status.setText("Новый формат: текст, три варианта ответа и номер правильного ответа (1–3). "
                + "Поддерживается старый формат .er с нумерацией вопросов и метками «а)», «б)», «в)».");
        constraints.gridx = 0;
        constraints.gridy = QUESTION_CATEGORIES.length;
        constraints.gridwidth = 3;
        constraints.weightx = 1;
        constraints.weighty = 1;
        constraints.fill = GridBagConstraints.BOTH;
        panel.add(new JScrollPane(status), constraints);

        JButton validateButton = new JButton("Проверить вопросы");
        JButton encryptButton = new JButton("Зашифровать пакет...");
        JPanel actions = new JPanel(new FlowLayout(FlowLayout.RIGHT));
        actions.add(validateButton);
        actions.add(encryptButton);
        constraints.gridy = QUESTION_CATEGORIES.length + 1;
        constraints.weighty = 0;
        constraints.fill = GridBagConstraints.HORIZONTAL;
        panel.add(actions, constraints);

        validateButton.addActionListener(event -> {
            final Path[] sources;
            try {
                sources = getQuestionSourcePaths(sourceFields);
            } catch (IOException | InvalidPathException e) {
                showError(e.getMessage());
                return;
            }
            setQuestionActionsEnabled(validateButton, encryptButton, false);
            status.setText("Проверка файлов...");
            new SwingWorker<Map<Category, Integer>, Void>() {
                @Override
                protected Map<Category, Integer> doInBackground() throws Exception {
                    return QuestionPackBuilder.validateSources(sources[0], sources[1], sources[2]);
                }

                @Override
                protected void done() {
                    setQuestionActionsEnabled(validateButton, encryptButton, true);
                    try {
                        status.setText(formatQuestionCounts(get()));
                    } catch (Exception e) {
                        Throwable cause = e.getCause() == null ? e : e.getCause();
                        status.setText("Проверка не пройдена: " + cause.getMessage());
                    }
                }
            }.execute();
        });

        encryptButton.addActionListener(event -> {
            final Path[] sources;
            try {
                sources = getQuestionSourcePaths(sourceFields);
            } catch (IOException | InvalidPathException e) {
                showError(e.getMessage());
                return;
            }
            final Path target = choosePackTarget();
            if (target == null) {
                return;
            }
            final char[] password = PasswordDialog.requestPassword("Пароль для шифрования пакета");
            if (password == null) {
                return;
            }
            setQuestionActionsEnabled(validateButton, encryptButton, false);
            status.setText("Проверка вопросов и создание зашифрованного пакета...");
            new SwingWorker<Map<Category, Integer>, Void>() {
                @Override
                protected Map<Category, Integer> doInBackground() throws Exception {
                    Map<Category, Integer> counts = QuestionPackBuilder.validateSources(sources[0], sources[1],
                            sources[2]);
                    QuestionPackBuilder.encrypt(sources[0], sources[1], sources[2], target, password);
                    return counts;
                }

                @Override
                protected void done() {
                    setQuestionActionsEnabled(validateButton, encryptButton, true);
                    try {
                        status.setText("Пакет создан: " + target.toAbsolutePath() + "\n"
                                + formatQuestionCounts(get()));
                        JOptionPane.showMessageDialog(panel, "Зашифрованный пакет вопросов создан.",
                                "Готово", JOptionPane.INFORMATION_MESSAGE);
                    } catch (Exception e) {
                        Throwable cause = e.getCause() == null ? e : e.getCause();
                        status.setText("Не удалось создать пакет: " + cause.getMessage());
                        showError("Не удалось создать пакет вопросов: " + cause.getMessage());
                    } finally {
                        Arrays.fill(password, '\0');
                    }
                }
            }.execute();
        });
        return panel;
    }

    private static void chooseSourceFile(JTextField pathField) {
        JFileChooser chooser = new JFileChooser();
        chooser.setDialogTitle("Выберите файл вопросов");
        chooser.setFileSelectionMode(JFileChooser.FILES_ONLY);
        chooser.setCurrentDirectory(getProjectDirectory());
        chooser.setFileFilter(new FileNameExtensionFilter("Файлы вопросов (*.er, *.q)", "er", "q"));
        if (chooser.showOpenDialog(null) == JFileChooser.APPROVE_OPTION) {
            pathField.setText(chooser.getSelectedFile().getAbsolutePath());
        }
    }

    private static File getProjectDirectory() {
        try {
            Path location = Paths.get(OrganizerMain.class.getProtectionDomain().getCodeSource()
                    .getLocation().toURI());
            if (!Files.isDirectory(location)) {
                location = location.getParent();
            }
            for (Path candidate = location; candidate != null; candidate = candidate.getParent()) {
                if (Files.isDirectory(candidate.resolve("questions"))
                        && Files.isDirectory(candidate.resolve("src").resolve("main").resolve("java")
                                .resolve("erudith"))) {
                    return candidate.toFile();
                }
            }
            return Paths.get(System.getProperty("user.dir")).toFile();
        } catch (URISyntaxException e) {
            throw new IllegalStateException("Не удалось определить папку проекта.", e);
        }
    }

    private static Path[] getQuestionSourcePaths(JTextField[] sourceFields) throws IOException {
        Path[] sources = new Path[sourceFields.length];
        for (int i = 0; i < sourceFields.length; i++) {
            String value = sourceFields[i].getText().trim();
            if (value.isEmpty()) {
                throw new IOException("Выберите файл для категории «" + QUESTION_CATEGORIES[i] + "».");
            }
            sources[i] = Paths.get(value);
        }
        return sources;
    }

    private static Path choosePackTarget() {
        JFileChooser chooser = new JFileChooser();
        chooser.setDialogTitle("Сохранить зашифрованный пакет вопросов");
        chooser.setFileSelectionMode(JFileChooser.FILES_ONLY);
        File projectDirectory = getProjectDirectory();
        chooser.setCurrentDirectory(projectDirectory);
        chooser.setSelectedFile(new File(projectDirectory, "questions.pack"));
        if (chooser.showSaveDialog(null) != JFileChooser.APPROVE_OPTION) {
            return null;
        }
        File selected = chooser.getSelectedFile();
        if (selected.exists() && JOptionPane.showConfirmDialog(null,
                "Файл уже существует. Перезаписать его?", "Подтверждение перезаписи",
                JOptionPane.YES_NO_OPTION, JOptionPane.WARNING_MESSAGE) != JOptionPane.YES_OPTION) {
            return null;
        }
        return selected.toPath();
    }

    private static String formatQuestionCounts(Map<Category, Integer> counts) {
        StringBuilder result = new StringBuilder("Проверка пройдена:\n");
        for (Category category : Category.values()) {
            result.append(category.label).append(" категория: ")
                    .append(counts.get(category)).append(" вопросов\n");
        }
        return result.toString().trim();
    }

    private static void setQuestionActionsEnabled(JButton validateButton, JButton encryptButton, boolean enabled) {
        validateButton.setEnabled(enabled);
        encryptButton.setEnabled(enabled);
    }

    private static void openCollector() {
        JFileChooser resultsChooser = new JFileChooser();
        resultsChooser.setDialogTitle("Выберите полученные файлы результатов");
        resultsChooser.setFileSelectionMode(JFileChooser.FILES_ONLY);
        resultsChooser.setMultiSelectionEnabled(true);
        resultsChooser.setFileFilter(new FileNameExtensionFilter("Зашифрованные результаты (*.enc)", "enc"));
        if (resultsChooser.showOpenDialog(null) != JFileChooser.APPROVE_OPTION) {
            return;
        }
        java.io.File[] selected = resultsChooser.getSelectedFiles();
        if (selected.length == 0) {
            showError("Не выбраны файлы результатов.");
            return;
        }

        char[] password = requestPassword("Общий пароль результатов");
        if (password == null) {
            return;
        }
        JFileChooser outputChooser = new JFileChooser();
        outputChooser.setDialogTitle("Выберите папку для сводных CSV-файлов");
        outputChooser.setFileSelectionMode(JFileChooser.DIRECTORIES_ONLY);
        outputChooser.setAcceptAllFileFilterUsed(false);
        outputChooser.setCurrentDirectory(new File(selected[0].getParent()));
        if (outputChooser.showSaveDialog(null) != JFileChooser.APPROVE_OPTION) {
            Arrays.fill(password, '\0');
            return;
        }

        final Path outputDirectory = outputChooser.getSelectedFile().toPath();
        if (containsExportFiles(outputDirectory)
                && JOptionPane.showConfirmDialog(null, "В папке уже есть файлы экспорта. Перезаписать их?",
                        "Подтверждение перезаписи", JOptionPane.YES_NO_OPTION,
                        JOptionPane.WARNING_MESSAGE) != JOptionPane.YES_OPTION) {
            Arrays.fill(password, '\0');
            return;
        }

        final List<Path> inputFiles = new ArrayList<Path>();
        for (java.io.File file : selected) {
            inputFiles.add(file.toPath());
        }
        final char[] selectedPassword = password;
        final JDialog progress = new JDialog((Frame) null, "Обработка результатов", Dialog.ModalityType.MODELESS);
        progress.setDefaultCloseOperation(WindowConstants.DO_NOTHING_ON_CLOSE);
        progress.add(new JLabel("Расшифровка и объединение файлов..."), BorderLayout.CENTER);
        progress.setSize(300, 90);
        progress.setLocationRelativeTo(null);

        SwingWorker<Void, Void> worker = new SwingWorker<Void, Void>() {
            @Override
            protected Void doInBackground() throws Exception {
                ResultsCollector.export(inputFiles, selectedPassword, outputDirectory);
                return null;
            }

            @Override
            protected void done() {
                progress.dispose();
                try {
                    get();
                    JOptionPane.showMessageDialog(null,
                            "Экспорт завершен. Созданы summary.csv, participants.csv, answers.csv и "
                                    + "completions.csv.\nCSV-файлы не зашифрованы — храните их в защищенном месте.",
                            "Готово", JOptionPane.INFORMATION_MESSAGE);
                } catch (Exception e) {
                    Throwable cause = e.getCause() == null ? e : e.getCause();
                    showError("Не удалось собрать результаты: " + cause.getMessage());
                } finally {
                    Arrays.fill(selectedPassword, '\0');
                }
            }
        };
        worker.execute();
        progress.setVisible(true);
    }

    private static boolean containsExportFiles(Path directory) {
        for (String filename : new String[] { "summary.csv", "participants.csv", "answers.csv", "completions.csv" }) {
            if (Files.exists(directory.resolve(filename))) {
                return true;
            }
        }
        return false;
    }

    private static char[] requestPassword(String title) {
        JPasswordField field = new JPasswordField();
        int result = JOptionPane.showConfirmDialog(null, field, title,
                JOptionPane.OK_CANCEL_OPTION, JOptionPane.PLAIN_MESSAGE);
        if (result != JOptionPane.OK_OPTION) {
            return null;
        }
        return field.getPassword();
    }

    private static void showError(String message) {
        JOptionPane.showMessageDialog(null, message == null ? "Неизвестная ошибка." : message,
                "Ошибка", JOptionPane.ERROR_MESSAGE);
    }
}
