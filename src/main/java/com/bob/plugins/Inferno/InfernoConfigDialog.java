package com.bob.plugins.Inferno;

import com.bob.plugins.Inferno.data.BoltChoice;
import com.bob.plugins.Inferno.data.InfernoMode;
import com.bob.plugins.Inferno.data.InventoryPreset;
import com.bob.plugins.Inferno.data.PrayerMode;
import com.bob.plugins.Inferno.platform.Loadout;
import com.bob.plugins.Inferno.platform.Log;
import com.bob.plugins.Inferno.platform.Rv;
import dev.reverie.api.Client;

import javax.swing.AbstractAction;
import javax.swing.BorderFactory;
import javax.swing.Box;
import javax.swing.BoxLayout;
import javax.swing.JButton;
import javax.swing.JComponent;
import javax.swing.JDialog;
import javax.swing.JLabel;
import javax.swing.JPanel;
import javax.swing.JPopupMenu;
import javax.swing.JRootPane;
import javax.swing.JScrollBar;
import javax.swing.JScrollPane;
import javax.swing.JTextField;
import javax.swing.KeyStroke;
import javax.swing.SwingUtilities;
import javax.swing.Timer;
import javax.swing.WindowConstants;
import javax.swing.border.Border;
import javax.swing.plaf.basic.BasicButtonUI;
import javax.swing.plaf.basic.BasicLabelUI;
import javax.swing.plaf.basic.BasicPanelUI;
import javax.swing.plaf.basic.BasicScrollBarUI;
import javax.swing.plaf.basic.BasicScrollPaneUI;
import javax.swing.plaf.basic.BasicTextFieldUI;
import javax.swing.plaf.basic.BasicViewportUI;
import javax.swing.text.AbstractDocument;
import javax.swing.text.AttributeSet;
import javax.swing.text.BadLocationException;
import javax.swing.text.DocumentFilter;
import java.awt.BasicStroke;
import java.awt.BorderLayout;
import java.awt.Color;
import java.awt.Component;
import java.awt.Cursor;
import java.awt.Dialog;
import java.awt.Dimension;
import java.awt.FlowLayout;
import java.awt.Font;
import java.awt.FontMetrics;
import java.awt.Graphics;
import java.awt.Graphics2D;
import java.awt.GridBagConstraints;
import java.awt.GridBagLayout;
import java.awt.Insets;
import java.awt.Polygon;
import java.awt.Rectangle;
import java.awt.RenderingHints;
import java.awt.Window;
import java.awt.event.ActionEvent;
import java.awt.event.FocusAdapter;
import java.awt.event.FocusEvent;
import java.awt.event.HierarchyEvent;
import java.awt.event.KeyEvent;
import java.awt.event.MouseAdapter;
import java.awt.event.MouseEvent;
import java.awt.event.WindowAdapter;
import java.awt.event.WindowEvent;
import java.lang.reflect.InvocationTargetException;
import java.util.HashMap;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.concurrent.CountDownLatch;
import java.util.function.Consumer;
import java.util.function.Supplier;

/**
 * The start-up settings window. The script thread waits in {@link #show} until Start or Cancel is
 * pressed or the window is closed; the window itself is modeless, so the game stays clickable (to
 * change gear for "Use worn"), and the player's own mouse is let through for as long as it is open.
 *
 * Reverie has no script-settings API, and its global Look-and-Feel (Radiance Substance with the
 * client's own dark skin) recolours ordinary Swing components whatever colours they are given. So
 * nothing here takes its look from the Look-and-Feel: every component either paints itself or is
 * pinned to a plain "basic" UI delegate with its colours set explicitly, and keeps that delegate if
 * the client re-applies its skin ({@code updateUI}).
 */
public final class InfernoConfigDialog {

    // Palette: dark slate with off-white text.
    static final Color WINDOW = new Color(0x1E2024);
    static final Color CARD = new Color(0x2A2D34);
    static final Color FIELD = new Color(0x16181B);
    static final Color TEXT = new Color(0xF0F2F5);
    static final Color MUTED = new Color(0xB4BAC4);
    static final Color LINE = new Color(0x5A606B);
    static final Color ACCENT = new Color(0xFF8A3D);
    static final Color ON = new Color(0x2ECC71);
    static final Color ON_DARK = new Color(0x1E8E4E);
    static final Color OFF = new Color(0x3A3E46);
    static final Color FOCUS = new Color(0x4DA3FF);
    static final Color SELECTION = new Color(0x2F6FBF);
    static final Color AMBER = new Color(0xFFB020);
    static final Color RED = new Color(0xFF5A5A);

    static final Font BODY = new Font(Font.SANS_SERIF, Font.PLAIN, 13);
    static final Font BOLD = new Font(Font.SANS_SERIF, Font.BOLD, 13);
    static final Font SMALL_BOLD = new Font(Font.SANS_SERIF, Font.BOLD, 11);
    static final Font SMALL = new Font(Font.SANS_SERIF, Font.PLAIN, 12);
    static final Font HEADER = new Font(Font.SANS_SERIF, Font.BOLD, 14);

    private InfernoConfigDialog() {
    }

    private static final Log log = Log.get(InfernoConfigDialog.class);

    /**
     * Shows the window and waits for it. On Start the edited values are written into {@code config}.
     * False when it was cancelled or closed.
     */
    public static boolean show(InfernoConfig config) {
        boolean[] started = {false};
        if (SwingUtilities.isEventDispatchThread()) {
            open(config, true, started, () -> { }); // cannot wait on the thread that paints it: modal here
            return started[0];
        }
        CountDownLatch closed = new CountDownLatch(1);
        JDialog[] dialog = {null};
        // The client blocks the player's mouse while a script runs, and the script is running already.
        Boolean handMouse = Rv.handMouse();
        try {
            SwingUtilities.invokeAndWait(() -> dialog[0] = open(config, false, started, closed::countDown));
            if (handMouse != null && Rv.setHandMouse(true)) {
                log.info("Settings window open: the player's mouse is let through to the game (it was {})", handMouse ? "on" : "blocked");
            } else {
                log.info("Settings window open: this client build has no switch for the player's mouse; use the client's own input buttons");
            }
            closed.await();
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
            SwingUtilities.invokeLater(() -> {
                if (dialog[0] != null) {
                    dialog[0].dispose();
                }
            });
            return false;
        } catch (InvocationTargetException e) {
            log.error("The settings window could not be opened", e.getCause());
            return false;
        } finally {
            if (handMouse != null) {
                Rv.setHandMouse(handMouse);
            }
        }
        return started[0];
    }

    /** The game's window, to own the settings window; null when there is none yet. */
    private static Window clientWindow() {
        try {
            java.awt.Canvas canvas = Client.getCanvas();
            return canvas == null ? null : SwingUtilities.getWindowAncestor(canvas);
        } catch (RuntimeException | LinkageError e) {
            return null;
        }
    }

    /**
     * Builds and shows the window. Modeless it returns at once and {@code onClosed} runs when the
     * window has gone, however it went; modal it returns when the window has gone.
     */
    private static JDialog open(InfernoConfig config, boolean modal, boolean[] started, Runnable onClosed) {
        Window owner = clientWindow();
        // Owned by the game window it stays in front of the game without covering other programs.
        JDialog dialog = new JDialog(owner, "Bob Inferno - build " + InfernoHelper.BUILD.split(" ")[0],
                modal ? Dialog.ModalityType.APPLICATION_MODAL : Dialog.ModalityType.MODELESS);
        try {
            // The operating system's title bar instead of one drawn by the client's skin.
            dialog.setUndecorated(false);
            dialog.getRootPane().setWindowDecorationStyle(JRootPane.NONE);
        } catch (RuntimeException ignored) {
            // keeps whatever frame it has
        }
        JPanel content = content(config, () -> {
            started[0] = true;
            dialog.dispose();
        }, dialog::dispose);
        dialog.setContentPane(content);
        dialog.getRootPane().setDefaultButton(null);
        dialog.setBackground(WINDOW);
        dialog.setDefaultCloseOperation(WindowConstants.DISPOSE_ON_CLOSE);
        dialog.addWindowListener(new WindowAdapter() {
            @Override
            public void windowClosed(WindowEvent e) {
                onClosed.run();
            }
        });
        dialog.pack();
        dialog.setLocationRelativeTo(owner);
        dialog.setVisible(true);
        return dialog;
    }

    /** Settings shown to the right of another one, on its row: the amount next to what it is an amount of. */
    private static final Map<String, String> PAIRED = Map.of("extraBolts", "extraBoltAmount", "bloodRunes", "bloodRuneAmount");

    /**
     * The whole window content. {@code onStart} runs after the edited values have been written into
     * {@code config}; {@code onCancel} runs without touching it.
     */
    static JPanel content(InfernoConfig config, Runnable onStart, Runnable onCancel) {
        Map<String, Supplier<String>> inputs = new LinkedHashMap<>();
        // How a preset writes a value into the control that shows it.
        Map<String, Consumer<String>> writers = new HashMap<>();
        DarkLabel description = new DarkLabel(" ", MUTED, BODY);
        description.setVerticalAlignment(JLabel.TOP);
        String idle = "Point at a setting to see what it does.";
        description.setText(wrap(idle));

        DarkPanel list = new DarkPanel(WINDOW);
        list.setLayout(new BoxLayout(list, BoxLayout.Y_AXIS));
        list.setBorder(BorderFactory.createEmptyBorder(10, 10, 10, 10));

        DarkPanel section = null;
        String sectionName = null;
        int row = 0;
        for (InfernoConfig.Option o : InfernoConfig.OPTIONS) {
            if (PAIRED.containsValue(o.key)) {
                continue; // drawn on its owner's row
            }
            if (!o.section.equals(sectionName)) {
                sectionName = o.section;
                section = new DarkPanel(CARD);
                section.setLayout(new GridBagLayout());
                section.setBorder(BorderFactory.createCompoundBorder(
                        BorderFactory.createLineBorder(LINE, 1), BorderFactory.createEmptyBorder(8, 10, 10, 10)));
                section.setAlignmentX(Component.LEFT_ALIGNMENT);
                DarkLabel header = new DarkLabel(sectionName.toUpperCase(), ACCENT, HEADER);
                GridBagConstraints h = new GridBagConstraints();
                h.gridx = 0;
                h.gridy = 0;
                h.gridwidth = 3;
                h.anchor = GridBagConstraints.WEST;
                h.insets = new Insets(0, 0, 8, 0);
                section.add(header, h);
                if (list.getComponentCount() > 0) {
                    list.add(Box.createVerticalStrut(10));
                }
                list.add(section);
                row = 1;
            }
            String value = config.get(o.key);
            JComponent input;
            Supplier<String> reader;
            switch (o.kind) {
                case "bool": {
                    Toggle toggle = new Toggle(Boolean.parseBoolean(value));
                    input = toggle;
                    reader = () -> String.valueOf(toggle.isOn());
                    writers.put(o.key, text -> toggle.set(Boolean.parseBoolean(text)));
                    break;
                }
                case "mode": {
                    Segmented<InfernoMode> mode = new Segmented<>(InfernoMode.values(), InfernoMode.valueOf(value));
                    input = mode;
                    reader = () -> mode.selected().name();
                    break;
                }
                case "prayerMode": {
                    Segmented<PrayerMode> prayer = new Segmented<>(PrayerMode.values(), PrayerMode.valueOf(value));
                    input = prayer;
                    reader = () -> prayer.selected().name();
                    break;
                }
                case "preset": {
                    Segmented<InventoryPreset> preset = new Segmented<>(InventoryPreset.values(), InventoryPreset.valueOf(value));
                    // Choosing a preset sets the switches it stands for, so what it turned on shows as ON.
                    // The slot counter and Start then read those switches like any others.
                    preset.onChange(() -> {
                        for (Map.Entry<String, String> set : InfernoConfig.presetValues(preset.selected()).entrySet()) {
                            Consumer<String> writer = writers.get(set.getKey());
                            if (writer != null) {
                                writer.accept(set.getValue());
                            }
                        }
                    });
                    input = preset;
                    reader = () -> preset.selected().name();
                    break;
                }
                case "bolts": {
                    Dropdown<BoltChoice> bolts = new Dropdown<>(BoltChoice.values(), BoltChoice.valueOf(value));
                    input = bolts;
                    reader = () -> bolts.selected().name();
                    break;
                }
                case "int": {
                    DarkField field = new DarkField(value, 6);
                    ((AbstractDocument) field.getDocument()).setDocumentFilter(new DigitsOnly());
                    input = field;
                    reader = field::getText;
                    writers.put(o.key, field::setText);
                    break;
                }
                default: {
                    DarkField field = new DarkField(value, 36);
                    input = field;
                    reader = field::getText;
                    break;
                }
            }
            DarkLabel label = new DarkLabel(o.label, TEXT, BODY);
            String tip = wrap("<b>" + o.label + "</b> - " + o.tooltip);
            MouseAdapter hover = new MouseAdapter() {
                @Override
                public void mouseEntered(MouseEvent e) {
                    description.setText(tip);
                }
            };
            label.addMouseListener(hover);
            input.addMouseListener(hover);
            input.addFocusListener(new FocusAdapter() {
                @Override
                public void focusGained(FocusEvent e) {
                    description.setText(tip);
                }
            });

            GridBagConstraints c = new GridBagConstraints();
            c.gridy = row++;
            c.insets = new Insets(3, 0, 3, 12);
            c.anchor = GridBagConstraints.WEST;
            c.gridx = 0;
            section.add(label, c);
            c.gridx = 1;
            c.weightx = 1;
            boolean wide = "text".equals(o.kind) || "loadout".equals(o.kind);
            c.fill = wide ? GridBagConstraints.HORIZONTAL : GridBagConstraints.NONE;
            String pairKey = PAIRED.get(o.key);
            c.gridwidth = "loadout".equals(o.kind) || pairKey != null ? 1 : 2;
            if (pairKey != null) {
                c.weightx = 0;
            }
            section.add(input, c);
            if (pairKey != null) {
                InfernoConfig.Option pair = InfernoConfig.option(pairKey);
                DarkField amount = new DarkField(config.get(pairKey), 6);
                ((AbstractDocument) amount.getDocument()).setDocumentFilter(new DigitsOnly());
                String pairTip = wrap("<b>" + pair.label + "</b> - " + pair.tooltip);
                amount.addMouseListener(new MouseAdapter() {
                    @Override
                    public void mouseEntered(MouseEvent e) {
                        description.setText(pairTip);
                    }
                });
                amount.addFocusListener(new FocusAdapter() {
                    @Override
                    public void focusGained(FocusEvent e) {
                        description.setText(pairTip);
                    }
                });
                DarkPanel amountBox = new DarkPanel(CARD);
                amountBox.setLayout(new FlowLayout(FlowLayout.LEFT, 8, 0));
                amountBox.add(new DarkLabel("Amount", MUTED, BODY));
                amountBox.add(amount);
                c.gridx = 2;
                c.weightx = 1;
                c.fill = GridBagConstraints.NONE;
                section.add(amountBox, c);
                inputs.put(pairKey, amount::getText);
                writers.put(pairKey, amount::setText);
            }
            if ("loadout".equals(o.kind)) {
                JTextField field = (JTextField) input;
                DarkButton worn = new DarkButton("Use worn", false);
                worn.addActionListener(e -> {
                    String now = Loadout.worn();
                    if (!now.isEmpty()) {
                        field.setText(now);
                        field.setCaretPosition(0);
                    }
                });
                worn.addMouseListener(new MouseAdapter() {
                    @Override
                    public void mouseEntered(MouseEvent e) {
                        description.setText(wrap("<b>Use worn</b> - Fill in with the equipment the character is wearing right now."));
                    }
                });
                c.gridx = 2;
                c.gridwidth = 1;
                c.weightx = 0;
                c.fill = GridBagConstraints.NONE;
                c.insets = new Insets(3, 0, 3, 0);
                section.add(worn, c);
            }
            inputs.put(o.key, reader);
        }

        DarkScroll scroll = new DarkScroll(list);
        scroll.setPreferredSize(new Dimension(780, 560));

        DarkButton start = new DarkButton("Start", true);
        DarkButton cancel = new DarkButton("Cancel", false);
        SlotCounter counter = new SlotCounter();
        DarkLabel notice = new DarkLabel(" ", AMBER, BODY);
        // The slots are counted from what the fields hold right now, by the code the bank trip uses.
        Runnable recount = () -> {
            InfernoConfig draft = config.copy();
            for (Map.Entry<String, Supplier<String>> in : inputs.entrySet()) {
                draft.set(in.getKey(), in.getValue().get());
            }
            List<InventoryPlan.Entry> plan = InventoryPlan.of(draft, draft.sacrificeCape() && !unlocked());
            int used = InventoryPlan.slots(plan);
            counter.show(used);
            start.setEnabled(used <= InventoryPlan.SLOTS);
            if (used > InventoryPlan.SLOTS) {
                int over = used - InventoryPlan.SLOTS;
                notice.colour(RED);
                notice.setText("Too many items: " + over + (over == 1 ? " slot" : " slots") + " over. Reduce potions or items to enable Start.");
            } else if (InventoryPlan.blowpipeBlocked(draft, plan)) {
                notice.colour(AMBER);
                notice.setText("Blowpipe + shield with 0 free slots: the blowpipe cannot be equipped until a potion is finished.");
            } else {
                notice.setText(" ");
            }
        };
        Runnable apply = () -> {
            recount.run();
            if (!start.isEnabled()) {
                return; // over 28 slots
            }
            for (Map.Entry<String, Supplier<String>> in : inputs.entrySet()) {
                config.set(in.getKey(), in.getValue().get());
            }
            onStart.run();
        };
        start.addActionListener(e -> apply.run());
        cancel.addActionListener(e -> onCancel.run());

        DarkPanel buttons = new DarkPanel(WINDOW);
        buttons.setLayout(new FlowLayout(FlowLayout.RIGHT, 8, 0));
        buttons.add(cancel);
        buttons.add(start);

        DarkPanel descriptionBox = new DarkPanel(CARD);
        descriptionBox.setLayout(new BorderLayout());
        descriptionBox.setBorder(BorderFactory.createCompoundBorder(
                BorderFactory.createLineBorder(LINE, 1), BorderFactory.createEmptyBorder(6, 10, 6, 10)));
        descriptionBox.setPreferredSize(new Dimension(780, 74));
        descriptionBox.add(description, BorderLayout.CENTER);

        DarkPanel south = new DarkPanel(WINDOW);
        south.setLayout(new BorderLayout(0, 8));
        south.setBorder(BorderFactory.createEmptyBorder(8, 10, 10, 10));
        south.add(descriptionBox, BorderLayout.CENTER);
        south.add(buttons, BorderLayout.SOUTH);

        DarkLabel hint = new DarkLabel(wrap("You can click the game while this window is open, e.g. to change gear for \"Use worn\"."
                + " If the game ignores your clicks, enable mouse and keyboard with the buttons on the bottom right of the"
                + " client next to the start/stop buttons."), MUTED, SMALL);
        DarkPanel north = new DarkPanel(WINDOW);
        north.setLayout(new GridBagLayout());
        north.setBorder(BorderFactory.createEmptyBorder(10, 12, 0, 12));
        GridBagConstraints n = new GridBagConstraints();
        n.gridx = 0;
        n.gridy = 0;
        n.weightx = 1;
        n.anchor = GridBagConstraints.WEST;
        north.add(notice, n);
        n.gridx = 1;
        n.weightx = 0;
        n.anchor = GridBagConstraints.EAST;
        north.add(counter, n);
        n.gridx = 0;
        n.gridy = 1;
        n.gridwidth = 2;
        n.anchor = GridBagConstraints.WEST;
        n.insets = new Insets(6, 0, 0, 0);
        north.add(hint, n);

        DarkPanel root = new DarkPanel(WINDOW);
        root.setLayout(new BorderLayout());
        root.add(north, BorderLayout.NORTH);
        root.add(scroll, BorderLayout.CENTER);
        root.add(south, BorderLayout.SOUTH);
        root.getInputMap(JComponent.WHEN_IN_FOCUSED_WINDOW).put(KeyStroke.getKeyStroke(KeyEvent.VK_ESCAPE, 0), "cancel");
        root.getActionMap().put("cancel", new AbstractAction() {
            @Override
            public void actionPerformed(ActionEvent e) {
                onCancel.run();
            }
        });
        recount.run();
        Timer live = new Timer(250, e -> recount.run());
        root.addHierarchyListener(e -> {
            if ((e.getChangeFlags() & HierarchyEvent.DISPLAYABILITY_CHANGED) != 0) {
                if (root.isDisplayable()) {
                    live.start();
                } else {
                    live.stop();
                }
            }
        });
        return root;
    }

    /** The Inferno is unlocked already, so no Fire cape goes in. Not known (not logged in) counts as unlocked. */
    private static boolean unlocked() {
        try {
            return InfernoHelper.unlocked();
        } catch (RuntimeException | LinkageError e) {
            return true;
        }
    }

    private static String wrap(String text) {
        return "<html><body style='width:560px'>" + text + "</body></html>";
    }

    private static void smooth(Graphics2D g) {
        g.setRenderingHint(RenderingHints.KEY_ANTIALIASING, RenderingHints.VALUE_ANTIALIAS_ON);
        g.setRenderingHint(RenderingHints.KEY_TEXT_ANTIALIASING, RenderingHints.VALUE_TEXT_ANTIALIAS_ON);
        g.setRenderingHint(RenderingHints.KEY_STROKE_CONTROL, RenderingHints.VALUE_STROKE_PURE);
    }

    // ---- components that do not depend on the Look-and-Feel ----

    /** A panel that always fills itself with its own colour. */
    static final class DarkPanel extends JPanel {
        private final Color fill;

        DarkPanel(Color fill) {
            this.fill = fill;
            setOpaque(true);
            setBackground(fill);
        }

        @Override
        public void updateUI() {
            setUI(new BasicPanelUI());
        }

        @Override
        protected void paintComponent(Graphics g) {
            g.setColor(fill == null ? WINDOW : fill);
            g.fillRect(0, 0, getWidth(), getHeight());
        }
    }

    static final class DarkLabel extends JLabel {
        private Color colour;
        private final Font face;

        DarkLabel(String text, Color colour, Font face) {
            super(text);
            this.colour = colour;
            this.face = face;
            style();
        }

        void colour(Color colour) {
            this.colour = colour;
            setForeground(colour);
        }

        private void style() {
            if (colour == null) {
                return; // called from the superclass constructor, before the fields are set
            }
            setOpaque(false);
            setForeground(colour);
            setFont(face);
        }

        @Override
        public void updateUI() {
            setUI(new BasicLabelUI());
            style();
        }
    }

    static final class DarkField extends JTextField {
        private boolean ready;

        DarkField(String text, int columns) {
            super(text, columns);
            ready = true;
            style();
            setCaretPosition(0);
            addFocusListener(new FocusAdapter() {
                @Override
                public void focusGained(FocusEvent e) {
                    setBorder(border(FOCUS));
                }

                @Override
                public void focusLost(FocusEvent e) {
                    setBorder(border(LINE));
                }
            });
        }

        private static Border border(Color line) {
            return BorderFactory.createCompoundBorder(BorderFactory.createLineBorder(line, 1), BorderFactory.createEmptyBorder(4, 6, 4, 6));
        }

        private void style() {
            if (!ready) {
                return;
            }
            setOpaque(true);
            setBackground(FIELD);
            setForeground(TEXT);
            setCaretColor(TEXT);
            setSelectionColor(SELECTION);
            setSelectedTextColor(Color.WHITE);
            setDisabledTextColor(MUTED);
            setFont(BODY);
            setBorder(border(isFocusOwner() ? FOCUS : LINE));
        }

        @Override
        public void updateUI() {
            setUI(new BasicTextFieldUI());
            style();
        }

        @Override
        public Dimension getMinimumSize() {
            return getPreferredSize();
        }
    }

    /** Whole numbers only. */
    static final class DigitsOnly extends DocumentFilter {
        private static String digits(String s) {
            return s == null ? "" : s.replaceAll("\\D", "");
        }

        @Override
        public void insertString(FilterBypass fb, int offset, String string, AttributeSet attr) throws BadLocationException {
            super.insertString(fb, offset, digits(string), attr);
        }

        @Override
        public void replace(FilterBypass fb, int offset, int length, String text, AttributeSet attrs) throws BadLocationException {
            super.replace(fb, offset, length, digits(text), attrs);
        }
    }

    /** A button that draws itself: green for the main action, slate otherwise. */
    static final class DarkButton extends JButton {
        private final boolean primary;
        private boolean hover;

        DarkButton(String text, boolean primary) {
            super(text);
            this.primary = primary;
            style();
            setCursor(Cursor.getPredefinedCursor(Cursor.HAND_CURSOR));
            addMouseListener(new MouseAdapter() {
                @Override
                public void mouseEntered(MouseEvent e) {
                    hover = true;
                    repaint();
                }

                @Override
                public void mouseExited(MouseEvent e) {
                    hover = false;
                    repaint();
                }
            });
        }

        private void style() {
            setContentAreaFilled(false);
            setBorderPainted(false);
            setFocusPainted(false);
            setOpaque(false);
            setFont(BOLD);
            setForeground(Color.WHITE);
            setBorder(BorderFactory.createEmptyBorder(6, 16, 6, 16));
            setMargin(new Insets(0, 0, 0, 0));
        }

        @Override
        public void updateUI() {
            setUI(new BasicButtonUI());
            style();
        }

        @Override
        protected void paintComponent(Graphics g0) {
            Graphics2D g = (Graphics2D) g0.create();
            smooth(g);
            boolean down = getModel().isArmed() && getModel().isPressed();
            Color fill = primary ? (down ? ON_DARK : hover ? new Color(0x35D97C) : ON) : (down ? OFF : hover ? new Color(0x4A4F58) : OFF);
            if (!isEnabled()) {
                fill = OFF;
            }
            g.setColor(fill);
            g.fillRoundRect(0, 0, getWidth() - 1, getHeight() - 1, 8, 8);
            g.setColor(isFocusOwner() ? FOCUS : primary && isEnabled() ? ON_DARK : LINE);
            g.drawRoundRect(0, 0, getWidth() - 1, getHeight() - 1, 8, 8);
            g.setFont(getFont());
            FontMetrics fm = g.getFontMetrics();
            String text = getText();
            g.setColor(!isEnabled() ? LINE : primary ? new Color(0x08130C) : TEXT);
            g.drawString(text, (getWidth() - fm.stringWidth(text)) / 2, (getHeight() - fm.getHeight()) / 2 + fm.getAscent());
            g.dispose();
        }
    }

    /**
     * An on/off switch drawn by hand: green with a white tick and "ON" when set, dark with a clear
     * outline and "OFF" when not. Click, Space or Enter flips it.
     */
    static final class Toggle extends JComponent {
        private static final int W = 64;
        private static final int H = 24;
        private boolean on;

        Toggle(boolean on) {
            this.on = on;
            setFocusable(true);
            setOpaque(false);
            setCursor(Cursor.getPredefinedCursor(Cursor.HAND_CURSOR));
            addMouseListener(new MouseAdapter() {
                @Override
                public void mousePressed(MouseEvent e) {
                    requestFocusInWindow();
                    flip();
                }
            });
            AbstractAction flip = new AbstractAction() {
                @Override
                public void actionPerformed(ActionEvent e) {
                    flip();
                }
            };
            getInputMap(WHEN_FOCUSED).put(KeyStroke.getKeyStroke(KeyEvent.VK_SPACE, 0), "flip");
            getInputMap(WHEN_FOCUSED).put(KeyStroke.getKeyStroke(KeyEvent.VK_ENTER, 0), "flip");
            getActionMap().put("flip", flip);
            addFocusListener(new FocusAdapter() {
                @Override
                public void focusGained(FocusEvent e) {
                    repaint();
                }

                @Override
                public void focusLost(FocusEvent e) {
                    repaint();
                }
            });
        }

        boolean isOn() {
            return on;
        }

        private void flip() {
            on = !on;
            repaint();
        }

        void set(boolean on) {
            this.on = on;
            repaint();
        }

        @Override
        public Dimension getPreferredSize() {
            return new Dimension(W + 2, H + 2);
        }

        @Override
        public Dimension getMinimumSize() {
            return getPreferredSize();
        }

        @Override
        protected void paintComponent(Graphics g0) {
            Graphics2D g = (Graphics2D) g0.create();
            smooth(g);
            int x = 1;
            int y = (getHeight() - H) / 2;
            g.setColor(on ? ON : FIELD);
            g.fillRoundRect(x, y, W, H, H, H);
            g.setStroke(new BasicStroke(isFocusOwner() ? 2f : 1.5f));
            g.setColor(isFocusOwner() ? FOCUS : on ? ON_DARK : MUTED);
            g.drawRoundRect(x, y, W, H, H, H);

            int knob = H - 6;
            int kx = on ? x + W - knob - 3 : x + 3;
            int ky = y + 3;
            g.setColor(on ? Color.WHITE : MUTED);
            g.fillOval(kx, ky, knob, knob);
            if (on) {
                // the tick, on the white knob
                g.setColor(ON_DARK);
                g.setStroke(new BasicStroke(2.4f, BasicStroke.CAP_ROUND, BasicStroke.JOIN_ROUND));
                int cx = kx + knob / 2;
                int cy = ky + knob / 2;
                g.drawPolyline(new int[] {cx - 5, cx - 1, cx + 5}, new int[] {cy, cy + 4, cy - 4}, 3);
            }
            g.setFont(SMALL_BOLD);
            FontMetrics fm = g.getFontMetrics();
            String text = on ? "ON" : "OFF";
            int tx = on ? x + 10 : x + W - fm.stringWidth(text) - 9;
            g.setColor(on ? new Color(0x08130C) : TEXT);
            g.drawString(text, tx, y + (H - fm.getHeight()) / 2 + fm.getAscent());
            g.dispose();
        }
    }

    /** "Inventory 26 / 28 · 2 free" in a pill: green with slots free, amber with none, red when over. */
    static final class SlotCounter extends JComponent {
        private int used = -1;

        SlotCounter() {
            setOpaque(false);
            setFont(BOLD);
        }

        void show(int used) {
            if (used != this.used) {
                this.used = used;
                revalidate();
                repaint();
            }
        }

        private String text() {
            int free = InventoryPlan.SLOTS - used;
            return "Inventory " + used + " / " + InventoryPlan.SLOTS + "  \u00b7  " + (free >= 0 ? free + " free" : -free + " over");
        }

        @Override
        public Dimension getPreferredSize() {
            // Wide enough for the longest text, so the header does not shift as the count changes.
            return new Dimension(getFontMetrics(getFont()).stringWidth("Inventory 188 / 28  \u00b7  160 over") + 24, 28);
        }

        @Override
        protected void paintComponent(Graphics g0) {
            Graphics2D g = (Graphics2D) g0.create();
            smooth(g);
            int free = InventoryPlan.SLOTS - used;
            Color colour = free > 0 ? ON : free == 0 ? AMBER : RED;
            g.setColor(FIELD);
            g.fillRoundRect(0, 0, getWidth() - 1, getHeight() - 1, 14, 14);
            g.setStroke(new BasicStroke(1.5f));
            g.setColor(colour);
            g.drawRoundRect(1, 1, getWidth() - 3, getHeight() - 3, 14, 14);
            g.setFont(getFont());
            FontMetrics fm = g.getFontMetrics();
            String text = text();
            g.drawString(text, (getWidth() - fm.stringWidth(text)) / 2, (getHeight() - fm.getHeight()) / 2 + fm.getAscent());
            g.dispose();
        }
    }

    /**
     * A drop-down drawn by hand: the current choice with an arrow; a click, Space or Enter opens the
     * list, Up and Down step through it.
     */
    static final class Dropdown<E> extends JComponent {
        private static final int H = 28;
        private static final int PAD = 10;
        private static final int ARROW = 22;
        private final E[] options;
        private int selected;

        Dropdown(E[] options, E initial) {
            this.options = options;
            for (int i = 0; i < options.length; i++) {
                if (options[i].equals(initial)) {
                    selected = i;
                }
            }
            setFocusable(true);
            setOpaque(false);
            setFont(BODY);
            setCursor(Cursor.getPredefinedCursor(Cursor.HAND_CURSOR));
            addMouseListener(new MouseAdapter() {
                @Override
                public void mousePressed(MouseEvent e) {
                    requestFocusInWindow();
                    open();
                }
            });
            addFocusListener(new FocusAdapter() {
                @Override
                public void focusGained(FocusEvent e) {
                    repaint();
                }

                @Override
                public void focusLost(FocusEvent e) {
                    repaint();
                }
            });
            bind(KeyEvent.VK_UP, "previous", () -> select(Math.max(0, selected - 1)));
            bind(KeyEvent.VK_DOWN, "next", () -> select(Math.min(options.length - 1, selected + 1)));
            bind(KeyEvent.VK_SPACE, "open", this::open);
            bind(KeyEvent.VK_ENTER, "open", this::open);
        }

        private void bind(int key, String name, Runnable action) {
            getInputMap(WHEN_FOCUSED).put(KeyStroke.getKeyStroke(key, 0), name + key);
            getActionMap().put(name + key, new AbstractAction() {
                @Override
                public void actionPerformed(ActionEvent e) {
                    action.run();
                }
            });
        }

        E selected() {
            return options[selected];
        }

        private void select(int index) {
            selected = index;
            repaint();
        }

        private void open() {
            JPopupMenu popup = new JPopupMenu();
            popup.setLayout(new BoxLayout(popup, BoxLayout.Y_AXIS));
            popup.setBorder(BorderFactory.createLineBorder(LINE, 1));
            popup.setBackground(FIELD);
            for (int i = 0; i < options.length; i++) {
                popup.add(new Row(i, popup));
            }
            popup.show(this, 0, getHeight());
        }

        /** One line of the open list. */
        private final class Row extends JComponent {
            private final int index;
            private boolean hover;

            Row(int index, JPopupMenu popup) {
                this.index = index;
                setOpaque(true);
                setFont(BODY);
                setCursor(Cursor.getPredefinedCursor(Cursor.HAND_CURSOR));
                addMouseListener(new MouseAdapter() {
                    @Override
                    public void mouseEntered(MouseEvent e) {
                        hover = true;
                        repaint();
                    }

                    @Override
                    public void mouseExited(MouseEvent e) {
                        hover = false;
                        repaint();
                    }

                    @Override
                    public void mousePressed(MouseEvent e) {
                        select(index);
                        popup.setVisible(false);
                    }
                });
            }

            @Override
            public Dimension getPreferredSize() {
                return new Dimension(Dropdown.this.getWidth(), H);
            }

            @Override
            public Dimension getMaximumSize() {
                return getPreferredSize();
            }

            @Override
            protected void paintComponent(Graphics g0) {
                Graphics2D g = (Graphics2D) g0.create();
                smooth(g);
                g.setColor(hover ? SELECTION : index == selected ? OFF : FIELD);
                g.fillRect(0, 0, getWidth(), getHeight());
                g.setFont(getFont());
                FontMetrics fm = g.getFontMetrics();
                g.setColor(TEXT);
                g.drawString(String.valueOf(options[index]), PAD, (getHeight() - fm.getHeight()) / 2 + fm.getAscent());
                g.dispose();
            }
        }

        @Override
        public Dimension getPreferredSize() {
            FontMetrics fm = getFontMetrics(getFont());
            int widest = 0;
            for (E option : options) {
                widest = Math.max(widest, fm.stringWidth(String.valueOf(option)));
            }
            return new Dimension(widest + 2 * PAD + ARROW, H);
        }

        @Override
        public Dimension getMinimumSize() {
            return getPreferredSize();
        }

        @Override
        protected void paintComponent(Graphics g0) {
            Graphics2D g = (Graphics2D) g0.create();
            smooth(g);
            g.setColor(FIELD);
            g.fillRoundRect(0, 0, getWidth() - 1, getHeight() - 1, 8, 8);
            g.setColor(isFocusOwner() ? FOCUS : LINE);
            g.drawRoundRect(0, 0, getWidth() - 1, getHeight() - 1, 8, 8);
            g.setFont(getFont());
            FontMetrics fm = g.getFontMetrics();
            g.setColor(TEXT);
            g.drawString(String.valueOf(options[selected]), PAD, (getHeight() - fm.getHeight()) / 2 + fm.getAscent());
            int cx = getWidth() - ARROW / 2 - 4;
            int cy = getHeight() / 2;
            Polygon arrow = new Polygon(new int[] {cx - 5, cx + 5, cx}, new int[] {cy - 2, cy - 2, cy + 4}, 3);
            g.setColor(MUTED);
            g.fillPolygon(arrow);
            g.dispose();
        }
    }

    /** A row of options of which one is selected (in place of a combo box, whose popup the skin would still draw). */
    static final class Segmented<E> extends JComponent {
        private static final int H = 28;
        private static final int PAD = 14;
        private final E[] options;
        private int selected;

        Segmented(E[] options, E initial) {
            this.options = options;
            for (int i = 0; i < options.length; i++) {
                if (options[i].equals(initial)) {
                    selected = i;
                }
            }
            setFocusable(true);
            setOpaque(false);
            setFont(BOLD);
            setCursor(Cursor.getPredefinedCursor(Cursor.HAND_CURSOR));
            addMouseListener(new MouseAdapter() {
                @Override
                public void mousePressed(MouseEvent e) {
                    requestFocusInWindow();
                    for (int i = 0; i < options.length; i++) {
                        if (cell(i).contains(e.getPoint())) {
                            select(i);
                        }
                    }
                }
            });
            getInputMap(WHEN_FOCUSED).put(KeyStroke.getKeyStroke(KeyEvent.VK_LEFT, 0), "previous");
            getInputMap(WHEN_FOCUSED).put(KeyStroke.getKeyStroke(KeyEvent.VK_RIGHT, 0), "next");
            getInputMap(WHEN_FOCUSED).put(KeyStroke.getKeyStroke(KeyEvent.VK_SPACE, 0), "next");
            getActionMap().put("previous", new AbstractAction() {
                @Override
                public void actionPerformed(ActionEvent e) {
                    select((selected + options.length - 1) % options.length);
                }
            });
            getActionMap().put("next", new AbstractAction() {
                @Override
                public void actionPerformed(ActionEvent e) {
                    select((selected + 1) % options.length);
                }
            });
            addFocusListener(new FocusAdapter() {
                @Override
                public void focusGained(FocusEvent e) {
                    repaint();
                }

                @Override
                public void focusLost(FocusEvent e) {
                    repaint();
                }
            });
        }

        E selected() {
            return options[selected];
        }

        private Runnable onChange = () -> { };

        /** Runs whenever another option is chosen. */
        void onChange(Runnable onChange) {
            this.onChange = onChange;
        }

        private void select(int index) {
            boolean changed = index != selected;
            selected = index;
            repaint();
            if (changed) {
                onChange.run();
            }
        }

        private int width(int i) {
            return getFontMetrics(BOLD).stringWidth(String.valueOf(options[i])) + 2 * PAD + 18;
        }

        private Rectangle cell(int index) {
            int x = 1;
            for (int i = 0; i < index; i++) {
                x += width(i);
            }
            return new Rectangle(x, (getHeight() - H) / 2, width(index), H);
        }

        @Override
        public Dimension getPreferredSize() {
            int w = 2;
            for (int i = 0; i < options.length; i++) {
                w += width(i);
            }
            return new Dimension(w, H + 2);
        }

        @Override
        public Dimension getMinimumSize() {
            return getPreferredSize();
        }

        @Override
        protected void paintComponent(Graphics g0) {
            Graphics2D g = (Graphics2D) g0.create();
            smooth(g);
            g.setFont(BOLD);
            FontMetrics fm = g.getFontMetrics();
            for (int i = 0; i < options.length; i++) {
                Rectangle r = cell(i);
                boolean chosen = i == selected;
                g.setColor(chosen ? ON : FIELD);
                g.fillRect(r.x, r.y, r.width, r.height);
                g.setColor(chosen ? ON_DARK : LINE);
                g.setStroke(new BasicStroke(1f));
                g.drawRect(r.x, r.y, r.width - 1, r.height - 1);
                String text = String.valueOf(options[i]);
                int tx = r.x + PAD + (chosen ? 18 : 9);
                int base = r.y + (r.height - fm.getHeight()) / 2 + fm.getAscent();
                if (chosen) {
                    g.setColor(new Color(0x08130C));
                    g.setStroke(new BasicStroke(2.4f, BasicStroke.CAP_ROUND, BasicStroke.JOIN_ROUND));
                    int cx = r.x + PAD + 4;
                    int cy = r.y + r.height / 2;
                    g.drawPolyline(new int[] {cx - 5, cx - 1, cx + 5}, new int[] {cy, cy + 4, cy - 4}, 3);
                }
                g.setColor(chosen ? new Color(0x08130C) : MUTED);
                g.drawString(text, tx, base);
            }
            if (isFocusOwner()) {
                Dimension d = getPreferredSize();
                g.setColor(FOCUS);
                g.setStroke(new BasicStroke(1.5f));
                g.drawRect(0, (getHeight() - H) / 2 - 1, d.width - 1, H + 1);
            }
            g.dispose();
        }
    }

    /** Scroll pane with a dark track and a light thumb. */
    static final class DarkScroll extends JScrollPane {
        DarkScroll(Component view) {
            super(view, VERTICAL_SCROLLBAR_AS_NEEDED, HORIZONTAL_SCROLLBAR_NEVER);
            style();
        }

        private void style() {
            setBorder(BorderFactory.createEmptyBorder());
            setOpaque(true);
            setBackground(WINDOW);
            if (getViewport() != null) {
                getViewport().setUI(new BasicViewportUI());
                getViewport().setOpaque(true);
                getViewport().setBackground(WINDOW);
            }
            JScrollBar bar = getVerticalScrollBar();
            if (bar != null) {
                bar.setUI(new DarkScrollBarUI());
                bar.setUnitIncrement(18);
                bar.setOpaque(true);
                bar.setBackground(WINDOW);
                bar.setBorder(BorderFactory.createEmptyBorder());
                bar.setPreferredSize(new Dimension(12, 0));
            }
        }

        @Override
        public void updateUI() {
            setUI(new BasicScrollPaneUI());
            style();
        }
    }

    static final class DarkScrollBarUI extends BasicScrollBarUI {
        private static JButton none() {
            JButton b = new JButton();
            b.setPreferredSize(new Dimension(0, 0));
            b.setMinimumSize(new Dimension(0, 0));
            b.setMaximumSize(new Dimension(0, 0));
            return b;
        }

        @Override
        protected JButton createDecreaseButton(int orientation) {
            return none();
        }

        @Override
        protected JButton createIncreaseButton(int orientation) {
            return none();
        }

        @Override
        protected void paintTrack(Graphics g, JComponent c, Rectangle r) {
            g.setColor(WINDOW);
            g.fillRect(r.x, r.y, r.width, r.height);
        }

        @Override
        protected void paintThumb(Graphics g0, JComponent c, Rectangle r) {
            Graphics2D g = (Graphics2D) g0.create();
            smooth(g);
            g.setColor(isDragging ? MUTED : LINE);
            g.fillRoundRect(r.x + 2, r.y + 2, r.width - 4, r.height - 4, 8, 8);
            g.dispose();
        }
    }
}
