package erudith;

import javax.swing.*;
import java.io.IOException;
import java.nio.file.*;
import java.util.*;
import java.util.List;

public final class Main {
    private Main() {
    }

    public static void main(String[] args) {
        try {
            if (args.length > 0 && "--encrypt".equals(args[0])) {
                if (args.length != 5) {
                    throw new IllegalArgumentException(
                            "Использование: --encrypt <младшая.txt> <средняя.txt> <старшая.txt> <пакет>");
                }

                QuestionPack.encrypt(Paths.get(args[1]), Paths.get(args[2]), Paths.get(args[3]), Paths.get(args[4]),
                        requestPassword("Пароль для шифрования пакета"));
                System.out.println("Зашифрованный пакет с тремя категориями сохранен: " + args[4]);
                return;
            }

            if (args.length > 0 && "--validate-questions".equals(args[0])) {
                if (args.length == 2) {
                    List<Question> questions = QuestionPack.readPlaintext(Paths.get(args[1]));
                    System.out.println("Проверка пройдена. Вопросов: " + questions.size());
                    return;
                }

                if (args.length != 4) {
                    throw new IllegalArgumentException(
                            "Использование: --validate-questions <младшая.txt> <средняя.txt> <старшая.txt>");
                }

                Map<Category, Integer> counts = QuestionPack.validateSources(
                        Paths.get(args[1]), Paths.get(args[2]), Paths.get(args[3]));
                for (Category category : Category.values()) {
                    System.out.println(category.label + " категория: " + counts.get(category) + " вопросов");
                }
                return;
            }

            final Options options = Options.parse(args);
            SwingUtilities.invokeLater(new Runnable() {
                @Override
                public void run() {
                    try {
                        DataStore store = new DataStore(options.data);
                        if (options.admin) {
                            openAdmin(store);
                        } else {
                            Map<Category, List<Question>> questions = QuestionPack.decrypt(options.questions,
                                    requestPassword("Пароль пакета вопросов"));
                            List<String> schools = readLines(Paths.get("resources", "school"));
                            new ParticipantWindow(questions, store, schools,
                                    readLines(Paths.get("resources", "class")), options.minutes).show();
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

    private static void openAdmin(DataStore store) throws IOException {
        String configuredPassword = System.getenv("ERUDITH_ADMIN_PASSWORD");
        if (configuredPassword == null || configuredPassword.isEmpty()) {
            throw new IllegalStateException("Для режима организатора задайте переменную ERUDITH_ADMIN_PASSWORD.");
        }
        JPasswordField field = new JPasswordField();
        int result = JOptionPane.showConfirmDialog(null, field, "Пароль организатора",
                JOptionPane.OK_CANCEL_OPTION, JOptionPane.PLAIN_MESSAGE);
        if (result != JOptionPane.OK_OPTION ||
                !configuredPassword.equals(new String(field.getPassword()))) {
            throw new SecurityException("Неверный пароль организатора.");
        }
        new AdminWindow(store).show();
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

    static void showError(String message) {
        JOptionPane.showMessageDialog(null, message == null ? "Неизвестная ошибка." : message,
                "Ошибка", JOptionPane.ERROR_MESSAGE);
    }

    private static final class Options {
        private Path questions = Paths.get("resources", "questions.pack");
        private Path data = Paths.get("data");
        private int minutes = 60;
        private boolean admin;

        private static Options parse(String[] args) {
            Options options = new Options();
            for (int i = 0; i < args.length; i++) {
                if ("--admin".equals(args[i])) {
                    options.admin = true;
                } else if ("--questions".equals(args[i]) && i + 1 < args.length) {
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
                            + ". Доступны --admin, --questions, --data и --minutes.");
                }
            }
            return options;
        }
    }
}
