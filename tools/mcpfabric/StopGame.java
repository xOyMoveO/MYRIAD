import java.awt.event.WindowAdapter;
import java.awt.event.WindowEvent;
import javax.swing.BorderFactory;
import javax.swing.JButton;
import javax.swing.JFrame;
import javax.swing.JPanel;
import javax.swing.SwingUtilities;

/** One window per watcher. Only an explicit user action returns the stop code. */
class StopGame {
    public static void main(String[] args) throws Exception {
        JFrame window = new JFrame("万象 · MYRIAD");
        SwingUtilities.invokeAndWait(() -> {
            JButton stop = new JButton("停止游戏");
            stop.addActionListener(event -> System.exit(42));
            JPanel content = new JPanel();
            content.setBorder(BorderFactory.createEmptyBorder(14, 42, 14, 42));
            content.add(stop);
            window.setContentPane(content);
            window.setDefaultCloseOperation(JFrame.DO_NOTHING_ON_CLOSE);
            window.addWindowListener(new WindowAdapter() {
                @Override public void windowClosing(WindowEvent event) { stop.doClick(0); }
            });
            window.setAutoRequestFocus(false);
            window.setResizable(false);
            window.pack();
            window.setLocationByPlatform(true);
            window.setVisible(true);
        });
        // The watcher owns the only writer. Normal cleanup and watcher death both close it.
        System.in.read();
        SwingUtilities.invokeLater(window::dispose);
    }
}
