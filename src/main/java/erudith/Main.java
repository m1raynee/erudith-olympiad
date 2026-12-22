package erudith;

import javax.swing.*;

import java.awt.Font;
import java.io.BufferedReader;
import java.io.IOException;
import java.io.InputStream;
import java.io.InputStreamReader;
import java.nio.file.*;
import java.util.*;

public final class Main {
    static final float FONT_SCALE = 2.0f;

    private Main() {
    }

    public static void main(String[] args) {
        try {
            final Options options = Options.parse(args);

            UIDefaults defaults = UIManager.getDefaults();
            for (Object key : defaults.keySet()) {
                Object value = defaults.get(key);
                if (value instanceof Font) {
                    Font font = (Font) value;
                    defaults.put(key, font.deriveFont(font.getSize2D() * FONT_SCALE));
                }
            }
            SwingUtilities.invokeLater(new Runnable() {
                @Override
                public void run() {
                    char[] password = null;
                    try {
                        List<String> departments = readLines(Paths.get("resources", "department"));
                        password = requestPassword("Пароль пакета вопросов и результатов");
                        String department = requestDepartment(departments);
                        if (department == null) {
                            return;
                        }
                        char[] closePassword = password.clone();
                        QuestionPackData questions = QuestionPack.decrypt(options.questions, password.clone());
                        DataStore store = new DataStore(options.data, password);
                        List<String> schools = readLines(Paths.get("resources", "school"));
                        for (String customSchool : readOptionalLines(Paths.get("resources", "school.custom"))) {
                            if (!schools.contains(customSchool)) {
                                schools.add(customSchool);
                            }
                        }
                        new ParticipantWindow(questions, store, schools,
                                gradeOptions(),
                                department, options.minutes, closePassword).show();
                    } catch (Exception e) {
                        showError(e.getMessage());
                    } finally {
                        if (password != null) {
                            Arrays.fill(password, '\0');
                        }
                    }
                }
            });
        } catch (Exception e) {
            System.err.println("Ошибка: " + e.getMessage());
            System.exit(1);
        }
    }

    private static char[] requestPassword(String title) {
        char[] password = PasswordDialog.requestPassword(title);
        if (password == null) {
            throw new IllegalStateException("Ввод пароля отменен.");
        }
        return password;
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

    static List<String> readLines(Path path) throws IOException {
        InputStream resource = null;
        if (!Files.exists(path)) {
            resource = Main.class.getResourceAsStream("/resources/" + path.getFileName().toString());
            if (resource == null) {
                throw new IOException("Не найден файл со списком или ресурс: " + path.toAbsolutePath());
            }
        }
        List<String> values = new ArrayList<String>();
        if (resource == null) {
            for (String line : Files.readAllLines(path, java.nio.charset.StandardCharsets.UTF_8)) {
                addLine(values, line);
            }
        } else {
            try (BufferedReader reader = new BufferedReader(
                    new InputStreamReader(resource, java.nio.charset.StandardCharsets.UTF_8))) {
                String line;
                while ((line = reader.readLine()) != null) {
                    addLine(values, line);
                }
            }
        }
        return values;
    }

    private static void addLine(List<String> values, String line) {
        String value = line.trim();
        if (!value.isEmpty() && !values.contains(value)) {
            values.add(value);
        }
    }

    static List<String> gradeOptions() {
        List<String> grades = new ArrayList<String>();
        for (int grade = 1; grade <= 11; grade++) {
            grades.add(Integer.toString(grade));
        }
        grades.add("1 курс");
        grades.add("2 курс");
        grades.add("3 курс");
        grades.add("Другое");
        return grades;
    }

    private static List<String> readOptionalLines(Path path) throws IOException {
        return Files.exists(path) ? readLines(path) : Collections.<String>emptyList();
    }

    static void showError(String message) {
        JOptionPane.showMessageDialog(null, message == null ? "Неизвестная ошибка." : message,
                "Ошибка", JOptionPane.ERROR_MESSAGE);
    }

    private static final class Options {
        private Path questions = defaultQuestionsPath();
        private Path data = Paths.get("data");
        private int minutes = 60;

        private static Path defaultQuestionsPath() {
            Path packaged = Paths.get("questions.pack");
            Path legacy = Paths.get("resources", "questions.pack");
            return Files.exists(packaged) || !Files.exists(legacy) ? packaged : legacy;
        }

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
