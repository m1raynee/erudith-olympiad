package erudith;

import javax.swing.*;
import javax.swing.table.DefaultTableModel;
import java.awt.*;
import java.io.IOException;
import java.nio.file.*;
import java.util.*;
import java.util.List;

final class AdminWindow {
    private final DataStore store;

    AdminWindow(DataStore store) {
        this.store = store;
    }

    void show() throws IOException {
        List<List<String>> participants = store.read("participants.csv");
        List<List<String>> completions = store.read("completions.csv");
        Map<String, List<String>> people = new HashMap<String, List<String>>();
        for (int i = 1; i < participants.size(); i++) {
            List<String> row = participants.get(i);
            if (row.size() >= 7) {
                people.put(row.get(0), row);
            }
        }
        Map<String, List<String>> results = new HashMap<String, List<String>>();
        int totalCorrect = 0;
        int totalQuestions = 0;
        for (int i = 1; i < completions.size(); i++) {
            List<String> row = completions.get(i);
            if (row.size() >= 5) {
                results.put(row.get(0), row);
                totalCorrect += Integer.parseInt(row.get(2));
                totalQuestions += Integer.parseInt(row.get(3));
            }
        }

        String average = totalQuestions == 0 ? "нет данных" :
                String.format(Locale.ROOT, "%.1f%%", totalCorrect * 100.0 / totalQuestions);
        JLabel summary = new JLabel("Участников: " + Math.max(0, participants.size() - 1)
                + "    Завершили: " + results.size() + "    Средний результат: " + average);
        String[] columns = {"ФИО", "Школа", "Класс / курс", "Год рождения", "Результат", "Статус"};
        DefaultTableModel model = new DefaultTableModel(columns, 0) {
            @Override
            public boolean isCellEditable(int row, int column) {
                return false;
            }
        };
        for (Map.Entry<String, List<String>> entry : people.entrySet()) {
            List<String> person = entry.getValue();
            List<String> result = results.get(entry.getKey());
            model.addRow(new Object[]{person.get(2), person.get(3), person.get(4), person.get(5),
                    result == null ? "" : result.get(2) + " / " + result.get(3),
                    result == null ? "Не завершено" : Boolean.parseBoolean(result.get(4)) ? "Время вышло" : "Завершено"});
        }
        JTable table = new JTable(model);
        table.setAutoCreateRowSorter(true);
        JFrame frame = new JFrame("Статистика олимпиады «Эрудит»");
        frame.setDefaultCloseOperation(WindowConstants.EXIT_ON_CLOSE);
        frame.add(summary, BorderLayout.NORTH);
        frame.add(new JScrollPane(table), BorderLayout.CENTER);
        JButton export = new JButton("Экспортировать расшифрованные CSV…");
        export.addActionListener(event -> exportCsv(frame));
        JPanel actions = new JPanel(new FlowLayout(FlowLayout.RIGHT));
        actions.add(export);
        frame.add(actions, BorderLayout.SOUTH);
        frame.setSize(900, 520);
        frame.setLocationRelativeTo(null);
        frame.setVisible(true);
    }

    private void exportCsv(Component parent) {
        JFileChooser chooser = new JFileChooser();
        chooser.setDialogTitle("Выберите папку для CSV-файлов");
        chooser.setFileSelectionMode(JFileChooser.DIRECTORIES_ONLY);
        if (chooser.showSaveDialog(parent) != JFileChooser.APPROVE_OPTION) {
            return;
        }

        Path directory = chooser.getSelectedFile().toPath();
        String[] filenames = {"participants.csv", "answers.csv", "completions.csv"};
        boolean overwrite = false;
        for (String filename : filenames) {
            if (Files.exists(directory.resolve(filename))) {
                overwrite = true;
                break;
            }
        }
        if (overwrite && JOptionPane.showConfirmDialog(parent,
                "В выбранной папке уже есть файлы экспорта. Перезаписать их?",
                "Подтверждение перезаписи", JOptionPane.YES_NO_OPTION, JOptionPane.WARNING_MESSAGE)
                != JOptionPane.YES_OPTION) {
            return;
        }

        try {
            store.exportCsv(directory);
            JOptionPane.showMessageDialog(parent,
                    "Расшифрованные CSV сохранены в:\n" + directory.toAbsolutePath()
                            + "\n\nЭти файлы не зашифрованы — храните их в защищенном месте.",
                    "Экспорт завершен", JOptionPane.INFORMATION_MESSAGE);
        } catch (IOException e) {
            Main.showError("Не удалось экспортировать результаты: " + e.getMessage());
        }
    }
}
