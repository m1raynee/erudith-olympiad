package erudith;

import javax.swing.*;
import javax.swing.filechooser.FileNameExtensionFilter;
import java.awt.BorderLayout;
import java.awt.Component;
import java.awt.Dialog;
import java.awt.Dimension;
import java.awt.FlowLayout;
import java.awt.Frame;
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
                    for (Map.Entry<Category, Integer> count : counts.entrySet()) {
                        System.out.println(count.getKey().label + " категория: " + count.getValue() + " вопросов");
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
        frame.setSize(1080, 650);
        frame.setLocationRelativeTo(null);
        frame.setVisible(true);
    }

    private static JPanel createQuestionPanel() {
        JPanel panel = new JPanel(new BorderLayout(8, 8));
        panel.setBorder(BorderFactory.createEmptyBorder(16, 16, 16, 16));
        final List<CategoryEditor> categoryEditors = new ArrayList<CategoryEditor>();
        categoryEditors.add(new CategoryEditor("Младшая", "0-10", "1-4"));
        categoryEditors.add(new CategoryEditor("Средняя", "11-14", "5-8"));
        categoryEditors.add(new CategoryEditor("Старшая", "15+", "9-14"));

        final JPanel rowsPanel = new JPanel();
        rowsPanel.setLayout(new BoxLayout(rowsPanel, BoxLayout.Y_AXIS));
        rebuildCategoryRows(rowsPanel, categoryEditors);
        JScrollPane rowsScroll = new JScrollPane(rowsPanel);
        rowsScroll.setBorder(BorderFactory.createTitledBorder("Категории и файлы вопросов"));

        JButton addCategoryButton = new JButton("Добавить категорию");
        addCategoryButton.addActionListener(event -> {
            if (categoryEditors.size() >= 100) {
                showError("В паке может быть не более 100 категорий.");
                return;
            }
            categoryEditors.add(new CategoryEditor("Новая категория", "", ""));
            rebuildCategoryRows(rowsPanel, categoryEditors);
        });
        JPanel instructions = new JPanel(new BorderLayout(8, 4));
        instructions.add(new JLabel("<html>Возрастные диапазоны задаются включительно: 0-10, 11-14, 15+. "
                + "Они не должны пересекаться или иметь пробелы между соседними диапазонами. Диапазоны классов "
                + "1–14 нужно назначить ровно по одному разу. В диапазоне 12–14 зашиты курсы 1–3; "
                + "в тестировании они показываются как курсы. «Другое» выбирается по возрасту.</html>"),
                BorderLayout.CENTER);
        instructions.add(addCategoryButton, BorderLayout.EAST);
        panel.add(instructions, BorderLayout.NORTH);
        panel.add(rowsScroll, BorderLayout.CENTER);

        final JTextArea status = new JTextArea(5, 50);
        status.setEditable(false);
        status.setLineWrap(true);
        status.setWrapStyleWord(true);
        status.setRows(3);
        status.setText("Новый формат: текст, три варианта ответа и номер правильного ответа (1–3). "
                + "Поддерживается старый формат .er с нумерацией вопросов и метками «а)», «б)», «в)».");

        JButton validateButton = new JButton("Проверить вопросы");
        JButton encryptButton = new JButton("Зашифровать пакет...");
        JCheckBox shuffleQuestions = new JCheckBox("Перемешивать вопросы", true);
        JCheckBox shuffleAnswers = new JCheckBox("Перемешивать варианты ответов", true);
        JPanel toggles = new JPanel(new FlowLayout(FlowLayout.LEFT));
        toggles.add(shuffleQuestions);
        toggles.add(shuffleAnswers);
        JPanel actions = new JPanel(new FlowLayout(FlowLayout.RIGHT));
        actions.add(validateButton);
        actions.add(encryptButton);
        JPanel controls = new JPanel(new BorderLayout());
        controls.add(toggles, BorderLayout.WEST);
        controls.add(actions, BorderLayout.EAST);
        JPanel bottom = new JPanel(new BorderLayout(4, 4));
        bottom.add(new JScrollPane(status), BorderLayout.CENTER);
        bottom.add(controls, BorderLayout.SOUTH);
        panel.add(bottom, BorderLayout.SOUTH);

        validateButton.addActionListener(event -> {
            final List<QuestionPackBuilder.CategorySource> sources;
            try {
                sources = getCategorySources(categoryEditors);
            } catch (IOException | InvalidPathException e) {
                showError(e.getMessage());
                return;
            }
            setQuestionActionsEnabled(validateButton, encryptButton, false);
            status.setText("Проверка файлов...");
            new SwingWorker<Map<Category, Integer>, Void>() {
                @Override
                protected Map<Category, Integer> doInBackground() throws Exception {
                    return QuestionPackBuilder.validateSources(sources);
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
            final List<QuestionPackBuilder.CategorySource> sources;
            try {
                sources = getCategorySources(categoryEditors);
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
            final boolean shouldShuffleQuestions = shuffleQuestions.isSelected();
            final boolean shouldShuffleAnswers = shuffleAnswers.isSelected();
            new SwingWorker<Map<Category, Integer>, Void>() {
                @Override
                protected Map<Category, Integer> doInBackground() throws Exception {
                    Map<Category, Integer> counts = QuestionPackBuilder.validateSources(sources);
                    QuestionPackBuilder.encrypt(sources, target, shouldShuffleQuestions, shouldShuffleAnswers,
                            password);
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

    private static void rebuildCategoryRows(JPanel rowsPanel, List<CategoryEditor> editors) {
        rowsPanel.removeAll();
        for (final CategoryEditor editor : editors) {
            JPanel row = editor.createPanel(new Runnable() {
                @Override
                public void run() {
                    if (editors.size() == 1) {
                        showError("В паке должна остаться хотя бы одна категория.");
                        return;
                    }
                    editors.remove(editor);
                    rebuildCategoryRows(rowsPanel, editors);
                }
            });
            row.setAlignmentX(JPanel.LEFT_ALIGNMENT);
            rowsPanel.add(row);
        }
        rowsPanel.add(Box.createVerticalGlue());
        rowsPanel.revalidate();
        rowsPanel.repaint();
    }

    private static List<QuestionPackBuilder.CategorySource> getCategorySources(List<CategoryEditor> editors)
            throws IOException {
        List<QuestionPackBuilder.CategorySource> sources = new ArrayList<QuestionPackBuilder.CategorySource>(
                editors.size());
        List<Category> categories = new ArrayList<Category>(editors.size());
        for (CategoryEditor editor : editors) {
            String name = editor.nameField.getText().trim();
            int[] ages = parseAgeRange(editor.ageRangeField.getText(), name);
            int[] grades = parseOptionalRange(editor.gradeRangeField.getText(), "классов", name);
            String source = editor.sourceField.getText().trim();
            if (source.isEmpty()) {
                throw new IOException("Выберите файл вопросов для категории «" + name + "».");
            }
            Category category = new Category(name, ages[0], ages[1], grades[0], grades[1]);
            categories.add(category);
            sources.add(new QuestionPackBuilder.CategorySource(category, Paths.get(source)));
        }
        Category.validateDefinitions(categories);
        return sources;
    }

    private static int[] parseAgeRange(String value, String categoryName) throws IOException {
        String range = value.trim();
        if (range.endsWith("+")) {
            int minimum = parseRangeNumber(range.substring(0, range.length() - 1).trim(),
                    "минимальный возраст", categoryName);
            return new int[] { minimum, Integer.MAX_VALUE };
        }
        return parseRange(range, "возраст", categoryName);
    }

    private static int[] parseOptionalRange(String value, String type, String categoryName) throws IOException {
        String range = value.trim();
        return range.isEmpty() ? new int[] { 0, 0 } : parseRange(range, type, categoryName);
    }

    private static int[] parseRange(String value, String type, String categoryName) throws IOException {
        int separator = value.indexOf('-');
        if (separator <= 0 || separator != value.lastIndexOf('-') || separator == value.length() - 1) {
            throw new IOException("Укажите диапазон " + type + " категории «" + categoryName
                    + "» в формате «от-до».");
        }
        int minimum = parseRangeNumber(value.substring(0, separator).trim(), "начало диапазона", categoryName);
        int maximum = parseRangeNumber(value.substring(separator + 1).trim(), "конец диапазона", categoryName);
        return new int[] { minimum, maximum };
    }

    private static int parseRangeNumber(String value, String description, String categoryName) throws IOException {
        try {
            return Integer.parseInt(value);
        } catch (NumberFormatException e) {
            throw new IOException("Некорректное значение («" + description + "») в категории «" + categoryName
                    + "».");
        }
    }

    private static final class CategoryEditor {
        private final JTextField nameField;
        private final JTextField ageRangeField;
        private final JTextField gradeRangeField;
        private final JTextField sourceField;

        private CategoryEditor(String name, String ageRange, String gradeRange) {
            nameField = new JTextField(name, 12);
            ageRangeField = new JTextField(ageRange, 8);
            gradeRangeField = new JTextField(gradeRange, 6);
            sourceField = new JTextField(32);
        }

        private JPanel createPanel(Runnable removeAction) {
            JPanel panel = new JPanel(new BorderLayout(6, 4));
            panel.setBorder(BorderFactory.createCompoundBorder(
                    BorderFactory.createEtchedBorder(), BorderFactory.createEmptyBorder(5, 6, 5, 6)));

            JPanel fields = new JPanel(new FlowLayout(FlowLayout.LEFT, 6, 2));
            fields.add(new JLabel("Название"));
            fields.add(nameField);
            fields.add(new JLabel("Возраст"));
            fields.add(ageRangeField);
            ageRangeField.setToolTipText("Включительный диапазон: 0-10 или 15+");
            fields.add(new JLabel("Классы"));
            fields.add(gradeRangeField);
            gradeRangeField.setToolTipText("Диапазон от 1 до 14, например 1-4; пусто, если не используется");
            panel.add(fields, BorderLayout.NORTH);

            JPanel source = new JPanel(new BorderLayout(6, 0));
            source.add(new JLabel("Файл вопросов"), BorderLayout.WEST);
            source.add(sourceField, BorderLayout.CENTER);
            JButton browseButton = new JButton("Обзор...");
            browseButton.addActionListener(event -> chooseSourceFile(sourceField));
            JButton removeButton = new JButton("Удалить");
            removeButton.addActionListener(event -> removeAction.run());
            JPanel actions = new JPanel(new FlowLayout(FlowLayout.RIGHT, 4, 0));
            actions.add(browseButton);
            actions.add(removeButton);
            source.add(actions, BorderLayout.EAST);
            panel.add(source, BorderLayout.CENTER);
            panel.setAlignmentX(Component.LEFT_ALIGNMENT);
            panel.setMaximumSize(new Dimension(Integer.MAX_VALUE, panel.getPreferredSize().height));
            return panel;
        }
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
        for (Map.Entry<Category, Integer> count : counts.entrySet()) {
            result.append(count.getKey().label).append(" категория: ")
                    .append(count.getValue()).append(" вопросов\n");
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
        JFileChooser packChooser = new JFileChooser();
        packChooser.setDialogTitle("Выберите пакет questions.pack для восстановления результатов v2");
        packChooser.setFileSelectionMode(JFileChooser.FILES_ONLY);
        packChooser.setAcceptAllFileFilterUsed(false);
        packChooser.setCurrentDirectory(getProjectDirectory());
        packChooser.setSelectedFile(new File(getProjectDirectory(), "questions.pack"));
        final QuestionPackData pack;
        if (packChooser.showOpenDialog(null) == JFileChooser.APPROVE_OPTION) {
            try {
                pack = QuestionPack.decrypt(packChooser.getSelectedFile().toPath(), password.clone());
            } catch (Exception e) {
                Arrays.fill(password, '\0');
                showError("Не удалось открыть пакет вопросов: " + e.getMessage());
                return;
            }
        } else {
            pack = null;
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
                ResultsCollector.export(inputFiles, selectedPassword, pack, outputDirectory);
                return null;
            }

            @Override
            protected void done() {
                progress.dispose();
                try {
                    get();
                    JOptionPane.showMessageDialog(null,
                            "Экспорт завершен. Созданы participants.csv, answers.csv и "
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
        for (String filename : new String[] { "participants.csv", "answers.csv", "completions.csv" }) {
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
