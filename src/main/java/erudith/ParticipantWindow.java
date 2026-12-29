package erudith;

import javax.swing.*;
import java.awt.*;
import java.awt.event.ComponentAdapter;
import java.awt.event.ComponentEvent;
import java.awt.event.WindowAdapter;
import java.awt.event.WindowEvent;
import java.awt.font.LineBreakMeasurer;
import java.awt.font.TextAttribute;
import javax.swing.text.SimpleAttributeSet;
import javax.swing.text.StyleConstants;
import java.text.AttributedCharacterIterator;
import java.text.AttributedString;
import java.io.BufferedReader;
import java.io.IOException;
import java.io.InputStream;
import java.io.InputStreamReader;
import java.nio.charset.StandardCharsets;
import java.nio.file.*;
import java.time.Year;
import java.util.*;
import java.util.List;

final class ParticipantWindow {
    private final QuestionPackData questionPack;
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
    private JLabel gradeLabel;
    private Participant participant;
    private JTextPane welcomeMessage;
    private final String welcomeString;
    private List<PresentedQuestion> presentation;
    private int questionIndex;
    private int score;
    private long startedAt;
    private long questionStartedAt;
    private long deadlineAt;
    private long remainingSeconds;
    private javax.swing.Timer timer;
    private JLabel timerLabel;
    private JLabel progressLabel;
    private JTextArea questionText;
    private JRadioButton[] answerButtons;
    private ButtonGroup answerGroup;
    private int questionContentWidth = -1;
    private char[] closePassword;

    ParticipantWindow(QuestionPackData questionPack, DataStore store, List<String> schools,
            List<String> grades, String department, int minutes, char[] closePassword) throws IOException {
        this.questionPack = questionPack;
        this.store = store;
        this.schools = new ArrayList<String>(schools);
        this.grades = new ArrayList<String>(grades);
        this.department = department;
        this.durationSeconds = minutes * 60;
        this.welcomeString = readWelcomeText();
        this.closePassword = Arrays.copyOf(closePassword, closePassword.length);
        Arrays.fill(closePassword, '\0');
        frame.setDefaultCloseOperation(WindowConstants.DO_NOTHING_ON_CLOSE);
        frame.addWindowListener(new WindowAdapter() {
            @Override
            public void windowClosing(WindowEvent event) {
                requestClose();
            }
        });
        root.add(createRegistrationPanel(), "registration");
        root.add(createWelcomePanel(), "welcome");
        root.add(createQuestionPanel(), "question");
        root.add(createCompletePanel(), "complete");
        frame.setContentPane(root);
    }

    private static String readWelcomeText() throws IOException {
        Path welcomePath = Paths.get("resources", "welcome.txt");
        InputStream input = Files.exists(welcomePath) ? Files.newInputStream(welcomePath)
                : ParticipantWindow.class.getResourceAsStream("/resources/welcome.txt");
        if (input == null) {
            throw new IOException("Не найден файл приветственного текста: " + welcomePath.toAbsolutePath());
        }
        try (BufferedReader reader = new BufferedReader(new InputStreamReader(input, StandardCharsets.UTF_8))) {
            StringBuilder text = new StringBuilder();
            String line;
            while ((line = reader.readLine()) != null) {
                if (text.length() > 0) {
                    text.append('\n');
                }
                text.append(line);
            }
            return text.toString();
        }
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
        frame.setExtendedState(JFrame.MAXIMIZED_BOTH);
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
        schoolBox.addActionListener(event -> updateGradeSelectionForSchool());
        gradeBox.addActionListener(event -> updateBirthYearVisibility());
        leaderField = new JTextField(28);

        int row = 0;
        addField(form, c, row++, "ФИО:", nameField);
        addField(form, c, row++, "Школа:", schoolBox);
        gradeLabel = addField(form, c, row++, "Класс:", gradeBox);
        yearLabel = addField(form, c, row++, "Год рождения:", yearField);
        addField(form, c, row, "Руководитель:", leaderField);
        updateGradeSelectionForSchool();
        updateBirthYearVisibility();

        JButton start = new JButton("Продолжить");
        start.addActionListener(event -> {
            if (preparePresentation()) {
                updateWelcomeText();
                cards.show(root, "welcome");
            }
        });
        GridBagConstraints button = (GridBagConstraints) c.clone();
        button.gridx = 1;
        button.gridy = row + 1;
        button.weightx = 1;
        form.add(start, button);
        JPanel content = new JPanel();
        content.setLayout(new BoxLayout(content, BoxLayout.Y_AXIS));
        content.add(form);
        content.add(new JLabel("Место проведения: " + department));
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

    private JPanel createWelcomePanel() {
        JPanel panel = new JPanel(new GridBagLayout());
        welcomeMessage = new JTextPane();
        welcomeMessage.setEditable(false);
        welcomeMessage.setFocusable(false);
        welcomeMessage.setOpaque(false);
        welcomeMessage.setBorder(null);
        welcomeMessage.setFont(welcomeMessage.getFont().deriveFont(Font.BOLD, 14f * Main.FONT_SCALE));
        welcomeMessage.setMargin(new Insets(12, 12, 12, 12));
        welcomeMessage.setAlignmentX(Component.CENTER_ALIGNMENT);
        SimpleAttributeSet centered = new SimpleAttributeSet();
        StyleConstants.setAlignment(centered, StyleConstants.ALIGN_CENTER);
        welcomeMessage.getStyledDocument().setParagraphAttributes(0,
                welcomeMessage.getStyledDocument().getLength(), centered, false);
        JButton start = new JButton("Начать олимпиаду");
        start.setAlignmentX(Component.CENTER_ALIGNMENT);
        start.addActionListener(event -> beginQuiz());
        JPanel content = new JPanel();
        content.setLayout(new BoxLayout(content, BoxLayout.Y_AXIS));
        content.add(welcomeMessage);
        content.add(start);
        GridBagConstraints contentConstraints = new GridBagConstraints();
        contentConstraints.gridx = 0;
        contentConstraints.gridy = 0;
        contentConstraints.weightx = 1;
        contentConstraints.fill = GridBagConstraints.HORIZONTAL;
        panel.add(content, contentConstraints);
        return panel;
    }

    private void updateWelcomeText() {
        int questionCount = presentation == null ? 0 : presentation.size();
        welcomeMessage.setText(String.format(welcomeString, questionCount));
        SimpleAttributeSet centered = new SimpleAttributeSet();
        StyleConstants.setAlignment(centered, StyleConstants.ALIGN_CENTER);
        welcomeMessage.getStyledDocument().setParagraphAttributes(0,
                welcomeMessage.getStyledDocument().getLength(), centered, false);
        welcomeMessage.setSize(900, Short.MAX_VALUE);
        Dimension textSize = welcomeMessage.getPreferredSize();
        welcomeMessage.setPreferredSize(new Dimension(900, textSize.height));
        welcomeMessage.setMaximumSize(new Dimension(Integer.MAX_VALUE, textSize.height));
        welcomeMessage.revalidate();
    }

    private JPanel createQuestionPanel() {
        JPanel panel = new JPanel(new BorderLayout(12, 12));
        panel.setBorder(BorderFactory.createEmptyBorder(18, 24, 18, 24));
        JPanel top = new JPanel(new BorderLayout());
        progressLabel = new JLabel();
        timerLabel = new JLabel();
        timerLabel.setFont(timerLabel.getFont().deriveFont(Font.BOLD, 18f * Main.FONT_SCALE));
        top.add(progressLabel, BorderLayout.WEST);
        top.add(timerLabel, BorderLayout.EAST);
        panel.add(top, BorderLayout.NORTH);

        JPanel center = new JPanel();
        center.setLayout(new BoxLayout(center, BoxLayout.Y_AXIS));
        questionText = new JTextArea();
        questionText.setEditable(false);
        questionText.setFocusable(false);
        questionText.setOpaque(false);
        questionText.setLineWrap(true);
        questionText.setWrapStyleWord(true);
        questionText.setBorder(null);
        questionText.setMargin(new Insets(0, 0, 0, 0));
        questionText.setFont(questionText.getFont().deriveFont(Font.BOLD, 18f * Main.FONT_SCALE));
        questionText.setAlignmentX(Component.LEFT_ALIGNMENT);
        center.addComponentListener(new ComponentAdapter() {
            @Override
            public void componentResized(ComponentEvent event) {
                updateQuestionContentWidth();
            }
        });
        answerButtons = new JRadioButton[3];
        answerGroup = new ButtonGroup();
        center.add(questionText);
        center.add(Box.createVerticalStrut(24));
        Icon radioButtonIcon = UIManager.getIcon("RadioButton.icon");
        for (int i = 0; i < answerButtons.length; i++) {
            answerButtons[i] = new JRadioButton();
            answerButtons[i].setIcon(new ScaledIcon(radioButtonIcon, Main.FONT_SCALE));
            answerButtons[i].setFont(answerButtons[i].getFont().deriveFont(16f * Main.FONT_SCALE));
            answerButtons[i].setAlignmentX(Component.LEFT_ALIGNMENT);
            answerGroup.add(answerButtons[i]);
            center.add(answerButtons[i]);
            center.add(Box.createVerticalStrut(12));
        }
        center.add(Box.createVerticalStrut(24));
        JButton next = new JButton("Ответить и продолжить");
        next.addActionListener(event -> submitAnswer());
        next.setAlignmentX(Component.LEFT_ALIGNMENT);
        center.add(next);
        panel.add(center, BorderLayout.CENTER);

        JButton finishEarly = new JButton("Завершить тест досрочно");
        finishEarly.addActionListener(event -> confirmEarlyFinish());
        panel.add(finishEarly, BorderLayout.SOUTH);
        return panel;
    }

    private void confirmEarlyFinish() {
        Object[] options = { "Да", "Нет" };
        int result = JOptionPane.showOptionDialog(frame,
                "Завершить тест досрочно? Будут учтены только уже сохраненные ответы.",
                "Досрочное завершение теста", JOptionPane.YES_NO_OPTION, JOptionPane.WARNING_MESSAGE,
                null, options, options[1]);
        if (result == JOptionPane.YES_OPTION) {
            finishQuiz(false);
        }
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
            updateGradeSelectionForSchool();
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
        if (!preparePresentation()) {
            cards.show(root, "registration");
            return;
        }
        String name = nameField.getText().trim();
        String school = selectedValue(schoolBox);
        String grade = selectedValue(gradeBox);
        String year = yearField.getText().trim();
        String leader = leaderField.getText().trim();
        int birthYear = 0;
        if (Category.requiresBirthYear(questionPack.categories, grade) && !year.isEmpty()) {
            birthYear = Integer.parseInt(year);
        }
        final Category category = Category.forParticipant(
                questionPack.categories, grade, birthYear, Year.now().getValue());

        participant = new Participant(name, school, grade, year, leader, department, category.label);
        startedAt = System.currentTimeMillis();
        questionStartedAt = startedAt;
        deadlineAt = startedAt + durationSeconds * 1000L;
        try {
            store.register(participant);
            store.beginTest(participant, startedAt);
        } catch (IOException e) {
            Main.showError("Не удалось сохранить данные участника: " + e.getMessage());
            return;
        }
        questionIndex = 0;
        score = 0;
        remainingSeconds = durationSeconds;
        renderQuestion();
        cards.show(root, "question");
        startTimer();
    }

    private boolean preparePresentation() {
        String name = nameField.getText().trim();
        String school = selectedValue(schoolBox);
        String grade = selectedValue(gradeBox);
        String year = yearField.getText().trim();
        String leader = leaderField.getText().trim();
        if (name.isEmpty() || school.isEmpty() || grade.isEmpty() || leader.isEmpty()) {
            Main.showError("Заполните ФИО, школу, класс и руководителя.");
            return false;
        }
        int birthYear = 0;
        if (Category.requiresBirthYear(questionPack.categories, grade)) {
            if (year.isEmpty()) {
                Main.showError("Для выбора категории по возрасту укажите год рождения.");
                return false;
            }
            try {
                birthYear = Integer.parseInt(year);
                if (birthYear < 1900 || birthYear > Year.now().getValue()) {
                    throw new NumberFormatException();
                }
            } catch (NumberFormatException e) {
                Main.showError("Укажите корректный год рождения.");
                return false;
            }
        }
        final Category category;
        try {
            category = Category.forParticipant(questionPack.categories, grade, birthYear, Year.now().getValue());
        } catch (IllegalArgumentException e) {
            Main.showError(e.getMessage());
            return false;
        }
        List<Question> questions = questionPack.questionSets.get(category);
        if (questions == null || questions.isEmpty()) {
            Main.showError("В зашифрованном пакете нет вопросов для категории «" + category.label + "».");
            return false;
        }
        presentation = new ArrayList<PresentedQuestion>();
        java.security.SecureRandom random = new java.security.SecureRandom();
        for (Question question : questions) {
            List<PresentedOption> options = new ArrayList<PresentedOption>();
            for (int i = 0; i < question.choices.size(); i++) {
                options.add(new PresentedOption(question.choices.get(i), i));
            }
            if (questionPack.shuffleAnswers) {
                Collections.shuffle(options, random);
            }
            presentation.add(new PresentedQuestion(question, options));
        }
        if (questionPack.shuffleQuestions) {
            Collections.shuffle(presentation, random);
        }
        return true;
    }

    private static String selectedValue(JComboBox<String> box) {
        Object value = box.isEditable() ? box.getEditor().getItem() : box.getSelectedItem();
        return value == null ? "" : value.toString().trim();
    }

    private void updateGradeSelectionForSchool() {
        boolean courseMode = isCourseInstitution(selectedValue(schoolBox));
        List<String> options = courseMode ? Main.courseOptions() : Main.classOptions();
        gradeBox.setModel(new DefaultComboBoxModel<String>(options.toArray(new String[options.size()])));
        gradeLabel.setText(courseMode ? "Курс:" : "Класс:");
        updateBirthYearVisibility();
    }

    static boolean isCourseInstitution(String school) {
        if (school == null) {
            return false;
        }
        String normalized = school.toUpperCase(Locale.ROOT);
        return normalized.contains("ТЕХНИКУМ")
                || normalized.contains("КОЛЛЕДЖ")
                || normalized.contains("УНИВЕРСИТ")
                || normalized.contains("НИЯУ")
                || normalized.contains("ГБПОУ")
                || normalized.contains("ВИТИ")
                || normalized.contains("ВТИТБИД")
                || normalized.contains("ВТММ")
                || normalized.contains("ДОНТКИИБ")
                || normalized.contains("ВПК")
                || normalized.contains("ВМК")
                || normalized.contains("ВТОПИТ");
    }

    private void updateBirthYearVisibility() {
        boolean visible = Category.requiresBirthYear(questionPack.categories, selectedValue(gradeBox));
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
        questionText.setText(current.question.text);
        questionContentWidth = -1;
        updateQuestionContentWidth();
        answerGroup.clearSelection();
    }

    private void updateQuestionContentWidth() {
        if (questionText == null || questionText.getParent() == null || presentation == null
                || presentation.isEmpty()) {
            return;
        }
        int width = questionText.getParent().getWidth();
        if (width <= 0 || width == questionContentWidth) {
            return;
        }
        questionContentWidth = width;
        questionText.setSize(width, Short.MAX_VALUE);
        int questionTextWidth = Math.max(1, width - questionText.getInsets().left - questionText.getInsets().right);
        int lineCount = wrappedLineCount(questionText.getText(), questionTextWidth);
        int textHeight = lineCount * questionText.getFontMetrics(questionText.getFont()).getHeight();
        questionText.setPreferredSize(new Dimension(width, textHeight));
        questionText.setMaximumSize(new Dimension(Integer.MAX_VALUE, textHeight));
        for (int i = 0; i < answerButtons.length; i++) {
            JRadioButton button = answerButtons[i];
            int textWidth = Math.max(1, width - button.getIcon().getIconWidth() - button.getIconTextGap()
                    - button.getInsets().left - button.getInsets().right
                    - button.getFontMetrics(button.getFont()).charWidth('М'));
            button.setText(wrappedHtml(presentation.get(questionIndex).options.get(i).text, textWidth));
            button.setMaximumSize(new Dimension(Integer.MAX_VALUE, button.getPreferredSize().height));
        }
        questionText.getParent().revalidate();
    }

    private int wrappedLineCount(String text, int width) {
        String normalized = text.replace("\r\n", "\n").replace('\r', '\n');
        String[] paragraphs = normalized.split("\n", -1);
        int lines = 0;
        for (String paragraph : paragraphs) {
            if (paragraph.isEmpty()) {
                lines++;
                continue;
            }
            AttributedString attributed = new AttributedString(paragraph);
            attributed.addAttribute(TextAttribute.FONT, questionText.getFont());
            AttributedCharacterIterator iterator = attributed.getIterator();
            LineBreakMeasurer measurer = new LineBreakMeasurer(iterator,
                    questionText.getFontMetrics(questionText.getFont()).getFontRenderContext());
            while (measurer.getPosition() < iterator.getEndIndex()) {
                measurer.nextLayout(width);
                lines++;
            }
        }
        return Math.max(1, lines);
    }

    private static String wrappedHtml(String text, int width) {
        String escapedText = text.replace("&", "&amp;").replace("<", "&lt;").replace(">", "&gt;")
                .replace("\r\n", "<br>").replace("\n", "<br>").replace("\r", "<br>");
        return "<html><div style='width:" + Math.max(1, width) + "px'>" + escapedText + "</div></html>";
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
        long answeredAt = System.currentTimeMillis();
        try {
            int originalSlot = originalSlot(current.question);
            store.saveAnswer(participant, originalSlot, option.originalIndex, answeredAt);
        } catch (IOException e) {
            Main.showError("Не удалось сохранить ответ. Тестирование остановлено: " + e.getMessage());
            if (timer != null) {
                timer.stop();
            }
            return;
        }
        questionStartedAt = answeredAt;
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

    static long elapsedSeconds(long questionStartedAt, long answeredAt) {
        return Math.max(0, (answeredAt - questionStartedAt) / 1000);
    }

    private int originalSlot(Question question) {
        for (Category category : questionPack.categories) {
            List<Question> questions = questionPack.questionSets.get(category);
            if (category.label.equals(participant.category)) {
                for (int i = 0; i < questions.size(); i++) {
                    if (questions.get(i).id == question.id) {
                        return i;
                    }
                }
            }
        }
        throw new IllegalArgumentException("Вопрос не найден в исходном пакете.");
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
            store.complete(participant, score, questionIndex, timedOut);
        } catch (IOException e) {
            Main.showError("Не удалось сохранить результат участника: " + e.getMessage());
            return;
        }
        cards.show(root, "complete");
    }

    private static final class PresentedOption {
        final String text;
        final int originalIndex;

        PresentedOption(String text, int originalIndex) {
            this.text = text;
            this.originalIndex = originalIndex;
        }
    }

    private static final class ScaledIcon implements Icon {
        private final Icon delegate;
        private final float scale;

        private ScaledIcon(Icon delegate, float scale) {
            this.delegate = delegate;
            this.scale = scale;
        }

        @Override
        public int getIconWidth() {
            return Math.round(delegate.getIconWidth() * scale);
        }

        @Override
        public int getIconHeight() {
            return Math.round(delegate.getIconHeight() * scale);
        }

        @Override
        public void paintIcon(Component component, Graphics graphics, int x, int y) {
            Graphics2D scaledGraphics = (Graphics2D) graphics.create();
            try {
                scaledGraphics.translate(x, y + Math.round(scale));
                scaledGraphics.scale(scale, scale);
                delegate.paintIcon(component, scaledGraphics, 0, 0);
            } finally {
                scaledGraphics.dispose();
            }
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
