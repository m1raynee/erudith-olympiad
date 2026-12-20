package erudith;

import javax.swing.*;
import javax.swing.filechooser.FileNameExtensionFilter;
import java.awt.BorderLayout;
import java.awt.Dialog;
import java.awt.Frame;
import java.io.File;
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
                    openCollector();
                }
            });
        } catch (Exception e) {
            System.err.println("Ошибка: " + e.getMessage());
            System.exit(1);
        }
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
