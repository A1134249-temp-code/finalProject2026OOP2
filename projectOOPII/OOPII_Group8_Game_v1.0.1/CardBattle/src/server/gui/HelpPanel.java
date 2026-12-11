package server.gui;

import gui.scene.WireButton;
import gui.view.ManualViewer;
import gui.view.Theme;

import javax.swing.JPanel;
import java.awt.BorderLayout;
import java.awt.CardLayout;
import java.awt.FlowLayout;
import java.nio.file.Path;

/**
 * 管理介面的「說明」頁籤：上方切換「管理介面手冊」與「資料格式」，下方是 {@link ManualViewer}。
 * 兩份手冊放在 Server 自己的 {@code server_data/manual/}，啟動時讀一次。
 * 編輯區的「格式說明」透過 {@link #showFormatFor(String)} 跳到目前檔案的章節（章節標題就是檔名，例如 levels.json）。
 */
public final class HelpPanel extends JPanel {

    public static final String SERVER_MANUAL = "server.md";
    public static final String DATA_FORMAT = "data_format.md";

    private final ManualViewer serverManual;
    private final ManualViewer dataFormat;
    private final WireButton serverButton = new WireButton("管理介面手冊");
    private final WireButton formatButton = new WireButton("資料格式");
    private final CardLayout cards = new CardLayout();
    private final JPanel body = new JPanel(cards);
    private ManualViewer shown;

    public HelpPanel(Path manualDir) {
        super(new BorderLayout(0, 6));
        setBackground(Theme.BG);
        serverManual = ManualViewer.load(manualDir.resolve(SERVER_MANUAL));
        dataFormat = ManualViewer.load(manualDir.resolve(DATA_FORMAT));
        JPanel bar = new JPanel(new FlowLayout(FlowLayout.LEFT, 6, 4));
        bar.setOpaque(false);
        bar.add(serverButton);
        bar.add(formatButton);
        add(bar, BorderLayout.NORTH);
        body.setOpaque(false);
        body.add(serverManual, SERVER_MANUAL);
        body.add(dataFormat, DATA_FORMAT);
        add(body, BorderLayout.CENTER);
        serverButton.addActionListener(e -> showServerManual());
        formatButton.addActionListener(e -> showDataFormat());
        showServerManual();
    }

    public void showServerManual() {
        show(serverManual, SERVER_MANUAL);
    }

    public void showDataFormat() {
        show(dataFormat, DATA_FORMAT);
    }

    /** 切到「資料格式」並跳到某個資料檔的章節；沒有這個章節時停在資料格式的目前位置，回傳 false。 */
    public boolean showFormatFor(String fileName) {
        showDataFormat();
        return dataFormat.showSection(fileName);
    }

    /** 目前顯示的手冊。 */
    public ManualViewer shown() {
        return shown;
    }

    public ManualViewer dataFormatViewer() {
        return dataFormat;
    }

    public ManualViewer serverManualViewer() {
        return serverManual;
    }

    public WireButton serverButton() {
        return serverButton;
    }

    public WireButton formatButton() {
        return formatButton;
    }

    private void show(ManualViewer viewer, String name) {
        shown = viewer;
        cards.show(body, name);
        serverButton.setSelectedLook(viewer == serverManual);
        formatButton.setSelectedLook(viewer == dataFormat);
    }
}
