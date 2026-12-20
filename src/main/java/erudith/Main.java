package erudith;

import javax.swing.*;
import java.io.IOException;
import java.nio.file.*;
import java.util.*;

public final class Main {
    private Main() {
    }

    public static void main(String[] args) {
        try {
            final Options options = Options.parse(args);
            SwingUtilities.invokeLater(new Runnable() {
                @Override
                public void run() {
                    try {
                        List<String> departments = readLines(Paths.get("resources", "department"));
                        String department = requestDepartment(departments);
                        if (department == null) {
                            return;
                        }
                        char[] password = requestPassword("Пароль пакета вопросов и результатов");
                        try {
                            char[] closePassword = password.clone();
                            Map<Category, List<Question>> questions = QuestionPack.decrypt(options.questions,
                                    password.clone());
                            DataStore store = new DataStore(options.data, password);
                            List<String> schools = readLines(Paths.get("resources", "school"));
                            for (String customSchool : readOptionalLines(Paths.get("resources", "school.custom"))) {
                                if (!schools.contains(customSchool)) {
                                    schools.add(customSchool);
                                }
                            }
                            new ParticipantWindow(questions, store, schools,
                                    readLines(Paths.get("resources", "class")),
                                    department, options.minutes, closePassword).show();
                        } finally {
                            Arrays.fill(password, '\0');
                        }
                    } catch (Exception e) {
                        showError(e.getMessage());
                    }
                }
            });
        } catch (Exception e) {
            System.err.println("Ошибка: " + e.getMessage());
            System.exit(1);
        }
    }

    private static char[] requestPassword(String title) {
        JPasswordField field = new JPasswordField();
        int result = JOptionPane.showConfirmDialog(null, field, title,
                JOptionPane.OK_CANCEL_OPTION, JOptionPane.PLAIN_MESSAGE);
        if (result != JOptionPane.OK_OPTION) {
            throw new IllegalStateException("Ввод пароля отменен.");
        }
        return field.getPassword();
    }

    private static String requestDepartment(List<String> departments) throws IOException {
        if (departments.isEmpty()) {
            throw new IOException("Список подразделений пуст: resources/department.");
        }
        JComboBox<String> departmentBox = new JComboBox<String>(departments.toArray(new String[departments.size()]));
        int result = JOptionPane.showConfirmDialog(null, departmentBox, "Выберите подразделение",
                JOptionPane.OK_CANCEL_OPTION, JOptionPane.PLAIN_MESSAGE);
        return result == JOptionPane.OK_OPTION ? (String) departmentBox.getSelectedItem() : null;
    }

    private static List<String> readLines(Path path) throws IOException {
        if (!Files.exists(path)) {
            throw new IOException("Не найден файл со списком: " + path.toAbsolutePath());
        }
        List<String> values = new ArrayList<String>();
        for (String line : Files.readAllLines(path, java.nio.charset.StandardCharsets.UTF_8)) {
            String value = line.trim();
            if (!value.isEmpty() && !values.contains(value)) {
                values.add(value);
            }
        }
        return values;
    }

    private static List<String> readOptionalLines(Path path) throws IOException {
        return Files.exists(path) ? readLines(path) : Collections.<String>emptyList();
    }

    static void showError(String message) {
        JOptionPane.showMessageDialog(null, message == null ? "Неизвестная ошибка." : message,
                "Ошибка", JOptionPane.ERROR_MESSAGE);
    }

    private static final class Options {
        private Path questions = Paths.get("resources", "questions.pack");
        private Path data = Paths.get("data");
        private int minutes = 60;

        private static Options parse(String[] args) {
            Options options = new Options();
            for (int i = 0; i < args.length; i++) {
                if ("--questions".equals(args[i]) && i + 1 < args.length) {
                    options.questions = Paths.get(args[++i]);
                } else if ("--data".equals(args[i]) && i + 1 < args.length) {
                    options.data = Paths.get(args[++i]);
                } else if ("--minutes".equals(args[i]) && i + 1 < args.length) {
                    options.minutes = Integer.parseInt(args[++i]);
                    if (options.minutes < 1) {
                        throw new IllegalArgumentException("Время должно быть от 1 минуты.");
                    }
                } else {
                    throw new IllegalArgumentException("Неизвестный параметр: " + args[i]
                            + ". Доступны --questions, --data и --minutes.");
                }
            }
            return options;
        }
    }
}
