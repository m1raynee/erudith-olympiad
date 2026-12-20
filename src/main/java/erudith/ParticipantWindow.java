package erudith;

import javax.swing.*;
import java.awt.*;
import java.awt.event.WindowAdapter;
import java.awt.event.WindowEvent;
import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.*;
import java.time.Year;
import java.util.*;
import java.util.List;

final class ParticipantWindow {
    private final Map<Category, List<Question>> questionSets;
    private final DataStore store;
    private final List<String> schools;
    private final List<String> grades;
    private final String department;
    private final int durationSeconds;
    private final JFrame frame = new JFrame("Олимпиада «Эрудит»");
    private final CardLayout cards = new CardLayout();
    private final JPanel root = new JPanel(cards);
    private JTextField nameField;
    private JTextField yearField;
    private JLabel yearLabel;
    private JTextField leaderField;
    private JComboBox<String> schoolBox;
    private JComboBox<String> gradeBox;
    private Participant participant;
    private List<PresentedQuestion> presentation;
    private int questionIndex;
    private int score;
    private long startedAt;
    private long deadlineAt;
    private long remainingSeconds;
    private javax.swing.Timer timer;
    private JLabel timerLabel;
    private JLabel progressLabel;
    private JLabel questionLabel;
    private JRadioButton[] answerButtons;
    private ButtonGroup answerGroup;
    private char[] closePassword;

    ParticipantWindow(Map<Category, List<Question>> questionSets, DataStore store, List<String> schools,
            List<String> grades, String department, int minutes, char[] closePassword) {
        this.questionSets = questionSets;
        this.store = store;
        this.schools = new ArrayList<String>(schools);
        this.grades = new ArrayList<String>(grades);
        this.department = department;
        this.grades.add(0, "");
        this.durationSeconds = minutes * 60;
        this.closePassword = Arrays.copyOf(closePassword, closePassword.length);
        Arrays.fill(closePassword, '\0');
        frame.setDefaultCloseOperation(WindowConstants.DO_NOTHING_ON_CLOSE);
        frame.addWindowListener(new WindowAdapter() {
            @Override
            public void windowClosing(WindowEvent event) {
                requestClose();
            }
        });
        frame.setSize(760, 540);
        frame.setMinimumSize(new Dimension(620, 420));
        frame.setLocationRelativeTo(null);
        root.add(createRegistrationPanel(), "registration");
        root.add(createQuestionPanel(), "question");
        root.add(createCompletePanel(), "complete");
        frame.setContentPane(root);
    }

    private void requestClose() {
        JPasswordField field = new JPasswordField();
        int result = JOptionPane.showConfirmDialog(frame, field, "Для закрытия окна введите пароль",
                JOptionPane.OK_CANCEL_OPTION, JOptionPane.PLAIN_MESSAGE);
        if (result != JOptionPane.OK_OPTION) {
            return;
        }
        char[] enteredPassword = field.getPassword();
        try {
            if (!verifyPassword(enteredPassword, closePassword)) {
                Main.showError("Неверный пароль.");
                return;
            }
            if (timer != null) {
                timer.stop();
            }
            Arrays.fill(closePassword, '\0');
            frame.dispose();
            System.exit(0);
        } finally {
            Arrays.fill(enteredPassword, '\0');
        }
    }

    static boolean verifyPassword(char[] enteredPassword, char[] expectedPassword) {
        if (enteredPassword == null || expectedPassword == null) {
            return false;
        }
        int difference = enteredPassword.length ^ expectedPassword.length;
        int length = Math.max(enteredPassword.length, expectedPassword.length);
        for (int i = 0; i < length; i++) {
            char entered = i < enteredPassword.length ? enteredPassword[i] : '\0';
            char expected = i < expectedPassword.length ? expectedPassword[i] : '\0';
            difference |= entered ^ expected;
        }
        return difference == 0;
    }

    void show() {
        cards.show(root, "registration");
        frame.setVisible(true);
    }

    private JPanel createRegistrationPanel() {
        JPanel panel = new JPanel(new GridBagLayout());
        JPanel form = new JPanel(new GridBagLayout());
        form.setBorder(BorderFactory.createTitledBorder("Данные участника"));
        GridBagConstraints c = new GridBagConstraints();
        c.insets = new Insets(6, 8, 6, 8);
        c.fill = GridBagConstraints.HORIZONTAL;
        c.weightx = 0;

        nameField = new JTextField(28);
        schoolBox = new JComboBox<String>(schools.toArray(new String[schools.size()]));
        schoolBox.setEditable(true);
        gradeBox = new JComboBox<String>(grades.toArray(new String[grades.size()]));
        gradeBox.setEditable(false);
        yearField = new JTextField(8);
        gradeBox.addActionListener(event -> updateBirthYearVisibility());
        leaderField = new JTextField(28);

        int row = 0;
        addField(form, c, row++, "ФИО:", nameField);
        addField(form, c, row++, "Школа:", schoolBox);
        addField(form, c, row++, "Подразделение:", new JLabel(department));
        addField(form, c, row++, "Класс / курс:", gradeBox);
        yearLabel = addField(form, c, row++, "Год рождения:", yearField);
        addField(form, c, row, "Руководитель:", leaderField);
        updateBirthYearVisibility();

        JButton start = new JButton("Начать олимпиаду");
        start.addActionListener(event -> beginQuiz());
        GridBagConstraints button = (GridBagConstraints) c.clone();
        button.gridx = 1;
        button.gridy = row + 1;
        button.weightx = 1;
        form.add(start, button);
        JPanel content = new JPanel();
        content.setLayout(new BoxLayout(content, BoxLayout.Y_AXIS));
        content.add(form);
        content.add(Box.createVerticalStrut(8));
        panel.add(content);
        return panel;
    }

    private static JLabel addField(JPanel panel, GridBagConstraints c, int row, String label, JComponent input) {
        JLabel fieldLabel = new JLabel(label);
        c.gridx = 0;
        c.gridy = row;
        c.weightx = 0;
        panel.add(fieldLabel, c);
        c.gridx = 1;
        c.weightx = 1;
        panel.add(input, c);
        return fieldLabel;
    }

    private JPanel createQuestionPanel() {
        JPanel panel = new JPanel(new BorderLayout(12, 12));
        panel.setBorder(BorderFactory.createEmptyBorder(18, 24, 18, 24));
        JPanel top = new JPanel(new BorderLayout());
        progressLabel = new JLabel();
        timerLabel = new JLabel();
        timerLabel.setFont(timerLabel.getFont().deriveFont(Font.BOLD, 18f));
        top.add(progressLabel, BorderLayout.WEST);
        top.add(timerLabel, BorderLayout.EAST);
        panel.add(top, BorderLayout.NORTH);

        JPanel center = new JPanel();
        center.setLayout(new BoxLayout(center, BoxLayout.Y_AXIS));
        questionLabel = new JLabel();
        questionLabel.setFont(questionLabel.getFont().deriveFont(Font.BOLD, 18f));
        questionLabel.setAlignmentX(Component.LEFT_ALIGNMENT);
        questionLabel.setVerticalAlignment(SwingConstants.TOP);
        answerButtons = new JRadioButton[3];
        answerGroup = new ButtonGroup();
        center.add(questionLabel);
        center.add(Box.createVerticalStrut(24));
        for (int i = 0; i < answerButtons.length; i++) {
            answerButtons[i] = new JRadioButton();
            answerButtons[i].setFont(answerButtons[i].getFont().deriveFont(16f));
            answerButtons[i].setAlignmentX(Component.LEFT_ALIGNMENT);
            answerGroup.add(answerButtons[i]);
            center.add(answerButtons[i]);
            center.add(Box.createVerticalStrut(12));
        }
        panel.add(center, BorderLayout.CENTER);

        JButton next = new JButton("Ответить и продолжить");
        next.addActionListener(event -> submitAnswer());
        JPanel bottom = new JPanel(new FlowLayout(FlowLayout.RIGHT));
        bottom.add(next);
        panel.add(bottom, BorderLayout.SOUTH);
        return panel;
    }

    private JPanel createCompletePanel() {
        JPanel panel = new JPanel(new GridBagLayout());
        JPanel content = new JPanel();
        content.setLayout(new BoxLayout(content, BoxLayout.Y_AXIS));
        JLabel message = new JLabel("Тестирование завершено. Спасибо за участие!");
        message.setAlignmentX(Component.CENTER_ALIGNMENT);
        JButton next = new JButton("Зарегистрировать следующего участника");
        next.setAlignmentX(Component.CENTER_ALIGNMENT);
        next.addActionListener(event -> {
            if (timer != null) {
                timer.stop();
            }
            participant = null;
            nameField.setText("");
            gradeBox.setSelectedIndex(0);
            yearField.setText("");
            updateBirthYearVisibility();
            leaderField.setText("");
            cards.show(root, "registration");
        });
        content.add(message);
        content.add(Box.createVerticalStrut(24));
        content.add(next);
        panel.add(content);
        return panel;
    }

    private void beginQuiz() {
        String name = nameField.getText().trim();
        String school = selectedValue(schoolBox);
        String grade = selectedValue(gradeBox);
        String year = yearField.getText().trim();
        String leader = leaderField.getText().trim();
        if (name.isEmpty() || school.isEmpty() || grade.isEmpty() || leader.isEmpty()) {
            Main.showError("Заполните ФИО, школу, класс / курс и руководителя.");
            return;
        }
        int birthYear = 0;
        if ("Другое".equals(grade)) {
            if (year.isEmpty()) {
                Main.showError("Для категории «Другое» укажите год рождения.");
                return;
            }
            try {
                birthYear = Integer.parseInt(year);
                if (birthYear < 1900 || birthYear > Year.now().getValue()) {
                    throw new NumberFormatException();
                }
            } catch (NumberFormatException e) {
                Main.showError("Укажите корректный год рождения.");
                return;
            }
        }
        Category category = Category.forParticipant(grade, birthYear, Year.now().getValue());
        List<Question> questions = questionSets.get(category);
        if (questions == null || questions.isEmpty()) {
            Main.showError("В зашифрованном пакете нет вопросов для категории «" + category.label + "».");
            return;
        }

        if (!schools.contains(school)) {
            schools.add(school);
            try {
                Path customSchools = Paths.get("resources", "school.custom");
                Files.createDirectories(customSchools.toAbsolutePath().getParent());
                Files.write(customSchools, (school + System.lineSeparator()).getBytes(StandardCharsets.UTF_8),
                        StandardOpenOption.CREATE, StandardOpenOption.APPEND);
            } catch (IOException e) {
                Main.showError("Не удалось сохранить новый вариант школы: " + e.getMessage());
                return;
            }
        }
        participant = new Participant(name, school, grade, year, leader, department);
        try {
            store.register(participant);
        } catch (IOException e) {
            Main.showError("Не удалось сохранить данные участника: " + e.getMessage());
            return;
        }
        presentation = new ArrayList<PresentedQuestion>();
        java.security.SecureRandom random = new java.security.SecureRandom();
        for (Question question : questions) {
            List<PresentedOption> options = new ArrayList<PresentedOption>();
            for (int i = 0; i < question.choices.size(); i++) {
                options.add(new PresentedOption(question.choices.get(i), i));
            }
            Collections.shuffle(options, random);
            presentation.add(new PresentedQuestion(question, options));
        }
        Collections.shuffle(presentation, random);
        questionIndex = 0;
        score = 0;
        remainingSeconds = durationSeconds;
        startedAt = System.currentTimeMillis();
        deadlineAt = startedAt + durationSeconds * 1000L;
        renderQuestion();
        cards.show(root, "question");
        startTimer();
    }

    private static String selectedValue(JComboBox<String> box) {
        Object value = box.isEditable() ? box.getEditor().getItem() : box.getSelectedItem();
        return value == null ? "" : value.toString().trim();
    }

    private void updateBirthYearVisibility() {
        boolean visible = "Другое".equals(selectedValue(gradeBox));
        yearField.setVisible(visible);
        yearLabel.setVisible(visible);
        if (!visible) {
            yearField.setText("");
        }
        Container form = yearField.getParent();
        form.revalidate();
        form.repaint();
    }

    private void renderQuestion() {
        PresentedQuestion current = presentation.get(questionIndex);
        progressLabel.setText("Вопрос " + (questionIndex + 1) + " из " + presentation.size());
        questionLabel.setText("<html><div style='width:640px'>" + escapeHtml(current.question.text) + "</div></html>");
        for (int i = 0; i < answerButtons.length; i++) {
            answerButtons[i].setText("<html><div style='width:620px'>" +
                    escapeHtml(current.options.get(i).text) + "</div></html>");
        }
        answerGroup.clearSelection();
    }

    private void submitAnswer() {
        int selected = -1;
        for (int i = 0; i < answerButtons.length; i++) {
            if (answerButtons[i].isSelected()) {
                selected = i;
                break;
            }
        }
        if (selected < 0) {
            Main.showError("Выберите один из трех вариантов ответа.");
            return;
        }
        PresentedQuestion current = presentation.get(questionIndex);
        PresentedOption option = current.options.get(selected);
        boolean correct = option.originalIndex == current.question.correctChoice;
        try {
            store.saveAnswer(participant, current.question, option.text, correct,
                    Math.max(0, (System.currentTimeMillis() - startedAt) / 1000));
        } catch (IOException e) {
            Main.showError("Не удалось сохранить ответ. Тестирование остановлено: " + e.getMessage());
            if (timer != null) {
                timer.stop();
            }
            return;
        }
        if (correct) {
            score++;
        }
        questionIndex++;
        if (questionIndex == presentation.size()) {
            finishQuiz(false);
        } else {
            renderQuestion();
        }
    }

    private void startTimer() {
        updateTimer();
        timer = new javax.swing.Timer(1000, event -> {
            remainingSeconds = Math.max(0, (deadlineAt - System.currentTimeMillis() + 999) / 1000);
            updateTimer();
            if (remainingSeconds <= 0) {
                finishQuiz(true);
            }
        });
        timer.start();
    }

    private void updateTimer() {
        long minutes = Math.max(0, remainingSeconds) / 60;
        long seconds = Math.max(0, remainingSeconds) % 60;
        timerLabel.setText(String.format("Осталось: %02d:%02d", minutes, seconds));
    }

    private void finishQuiz(boolean timedOut) {
        if (timer != null) {
            timer.stop();
        }
        try {
            store.complete(participant, score, presentation.size(), timedOut);
        } catch (IOException e) {
            Main.showError("Не удалось сохранить результат участника: " + e.getMessage());
            return;
        }
        cards.show(root, "complete");
    }

    private static String escapeHtml(String text) {
        return text.replace("&", "&amp;").replace("<", "&lt;").replace(">", "&gt;");
    }

    private static final class PresentedOption {
        final String text;
        final int originalIndex;

        PresentedOption(String text, int originalIndex) {
            this.text = text;
            this.originalIndex = originalIndex;
        }
    }

    private static final class PresentedQuestion {
        final Question question;
        final List<PresentedOption> options;

        PresentedQuestion(Question question, List<PresentedOption> options) {
            this.question = question;
            this.options = options;
        }
    }
}
