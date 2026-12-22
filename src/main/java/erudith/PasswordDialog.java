package erudith;

import javax.swing.JPasswordField;
import javax.swing.JOptionPane;

final class PasswordDialog {
    private PasswordDialog() {
    }

    static char[] requestPassword(String title) {
        JPasswordField field = new JPasswordField();
        int result = JOptionPane.showConfirmDialog(null, field, title,
                JOptionPane.OK_CANCEL_OPTION, JOptionPane.PLAIN_MESSAGE);
        return result == JOptionPane.OK_OPTION ? field.getPassword() : null;
    }
}
