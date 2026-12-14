package com.soulrend.overhaul.profile;

import java.awt.Component;
import java.awt.Container;
import java.time.Instant;
import java.util.EnumMap;
import java.util.List;
import javax.swing.*;
import static com.soulrend.overhaul.profile.PlayerExperience.*;

/** Standalone headless regression harness; also invoked from JUnit. */
public final class PlayerExperienceChecks {
    private static int assertions;
    private static void check(boolean value, String message) {
        assertions++;
        if (!value) throw new AssertionError(message);
    }
    private static final class Store implements Settings {
        final EnumMap<Preference,Object> values = new EnumMap<>(Preference.class);
        boolean reject;
        Store() {
            for (Preference key : Preference.values()) values.put(key, key.min < 0 ? Boolean.TRUE : key.min);
        }
        public Object read(Preference key) { return values.get(key); }
        public void write(Preference key, Object value) { if (!reject) values.put(key, value); }
    }
    private static String text(Component c) {
        if (c instanceof JTextArea) return ((JTextArea)c).getText();
        StringBuilder out = new StringBuilder();
        if (c instanceof Container) for (Component child : ((Container)c).getComponents()) out.append(text(child)).append("\n");
        return out.toString();
    }
    private static <T extends JComponent> T find(Component root, Class<T> type, String accessibleName) {
        if (type.isInstance(root) && accessibleName.equals(((JComponent)root).getAccessibleContext().getAccessibleName()))
            return type.cast(root);
        if (root instanceof Container) for (Component c : ((Container)root).getComponents()) {
            T hit = find(c, type, accessibleName);
            if (hit != null) return hit;
        }
        return null;
    }
    private static void layout(Container root) {
        root.doLayout();
        for (Component child : root.getComponents()) if (child instanceof Container) layout((Container) child);
    }
    private static boolean fits(Container root) {
        for (Component child : root.getComponents()) {
            if (!child.isVisible()) continue;
            if (child.getX() < 0 || child.getY() < 0 || child.getX() + child.getWidth() > root.getWidth()
                || child.getY() + child.getHeight() > root.getHeight()) return false;
            if (child instanceof JTextArea && child.getPreferredSize().height > child.getHeight()) return false;
            // Inspect authored panels, not the LAF's internal spinner/editor children.
            if (child instanceof JPanel && !fits((Container) child)) return false;
        }
        return true;
    }
    private static Diagnostics state(Verification verification, Connection connection) {
        return new Diagnostics("0.1.0-dev", Environment.STAGING, connection,
            Transport.UNAVAILABLE, Transport.ACTIVE, verification, Instant.parse("2026-12-14T12:00:00Z"), 2L);
    }
    private static void run() {
        assertions = 0;
        Store store = new Store();
        int[] review = {0};
        PlayerExperience ui = new PlayerExperience(store, () -> review[0]++, null);
        Profile a = new Profile("Fixture A", "<html>Character A", "Ironman",
            List.of("Linked A"), List.of("Classic trial"), List.of(), List.of("Events: 1"),
            List.of(new Award("Trial participant", "Confirmed", AwardState.EARNED),
                new Award("Future milestone", "Not earned", AwardState.LOCKED)));
        long first = ui.invalidate();
        check(ui.publish(first, a, Consent.ENABLED, Capture.CLASSIC_ACTIVE,
            state(Verification.VERIFIED, Connection.CONNECTED), "Classic trial"), "current response");
        check(text(ui.profilePanel()).contains("<html>Character A"), "plain text, no HTML parsing");
        check(text(ui.awardsPanel()).contains("Earned") && text(ui.awardsPanel()).contains("Locked"), "explicit awards");
        check(text(ui.privacyPanel()).contains("RECORDING ACTIVE"), "capture state");
        check(text(ui.privacyPanel()).contains("Recording event: Classic trial"), "authorized event");
        JButton consent = find(ui.privacyPanel(), JButton.class, "Review screenshot consent");
        check(consent != null && consent.isEnabled(), "existing consent action");
        consent.doClick(0);
        check(review[0] == 1, "explicit review callback");
        for (int width : new int[]{200, 225, 260, 320}) {
            for (JComponent panel : List.of(ui.profilePanel(), ui.awardsPanel(), ui.settingsPanel(), ui.privacyPanel(), ui.diagnosticsPanel())) {
                panel.setSize(width, 1);
                panel.setSize(width, panel.getPreferredSize().height);
                layout(panel);
                check(fits(panel), "panel fits width " + width);
            }
        }
        long second = ui.invalidate();
        check(!text(ui.profilePanel()).contains("Fixture A") && !text(ui.awardsPanel()).contains("Trial participant"), "clear on switch");
        check(!text(ui.privacyPanel()).contains("Classic trial"), "privacy clear on switch");
        consent.doClick(0);
        check(review[0] == 1, "detached action ignored");
        check(!ui.publish(first, a, Consent.ENABLED, Capture.CLASSIC_ACTIVE, state(Verification.VERIFIED, Connection.CONNECTED)), "late response rejected");
        check(ui.publish(second, a, Consent.DECLINED, Capture.INACTIVE, state(Verification.OTHER_ACCOUNT, Connection.CONNECTED)), "new response");
        check(!text(ui.profilePanel()).contains("Fixture A"), "unverified profile hidden");
        check(!text(ui.awardsPanel()).contains("Trial participant"), "unverified awards hidden");
        check(text(ui.privacyPanel()).contains("Recording inactive") && text(ui.privacyPanel()).contains("declined"), "declined state");
        check(!find(ui.privacyPanel(), JButton.class, "Review screenshot consent").isEnabled(), "unverified consent disabled");
        check(!ui.publish(second, a, Consent.ENABLED, Capture.CLASSIC_ACTIVE, state(Verification.VERIFIED, Connection.CONNECTED)), "duplicate response rejected");
        JCheckBox popup = find(ui.settingsPanel(), JCheckBox.class, Preference.SELF_POPUP.label);
        check(popup != null && popup.isSelected(), "existing preference read");
        popup.doClick(0);
        check(Boolean.FALSE.equals(store.read(Preference.SELF_POPUP)), "writes existing key");
        ui.refreshSettings();
        check(!find(ui.settingsPanel(), JCheckBox.class, Preference.SELF_POPUP.label).isSelected(), "persisted across rebuild");
        popup.doClick(0);
        check(Boolean.FALSE.equals(store.read(Preference.SELF_POPUP)), "detached control ignored");
        JSpinner volume = find(ui.settingsPanel(), JSpinner.class, Preference.VOLUME.label);
        volume.setValue(42);
        check(Integer.valueOf(42).equals(store.read(Preference.VOLUME)), "volume persisted");
        store.reject = true;
        volume.setValue(43);
        check(Integer.valueOf(42).equals(volume.getValue()), "failed write restored");
        check(text(ui.settingsPanel()).contains("could not be verified"), "failed write explained");
        store.values.remove(Preference.POPUP_SIZE);
        ui.refreshSettings();
        check(find(ui.settingsPanel(), JSpinner.class, Preference.POPUP_SIZE.label) == null, "missing key not synthesized");
        check(Preference.VOLUME.key.equals("bannerSoundVolume") && Preference.POPUP_SIZE.key.equals("bingoPopupScale"), "legacy keys");
        Diagnostics unsafe = new Diagnostics("https://private.example/token=secret", Environment.STAGING,
            Connection.OFFLINE, Transport.UNKNOWN, Transport.UNKNOWN, Verification.UNKNOWN, null, -1L);
        check(!unsafe.export().contains("secret") && !unsafe.export().contains("https"), "export redaction");
        check(unsafe.export().contains("Pending evidence: Unknown"), "unknown queue not zero");
        check(!state(Verification.VERIFIED, Connection.CONNECTED).export().contains("Fixture A"), "profile excluded from report");
        long third = ui.invalidate();
        ui.dispose();
        check(!ui.publish(third, a, Consent.ENABLED, Capture.CLASSIC_ACTIVE, state(Verification.VERIFIED, Connection.CONNECTED)), "disposed scope rejected");
    }
    public static void verify() throws Exception {
        SwingUtilities.invokeAndWait(PlayerExperienceChecks::run);
    }
    public static void main(String[] args) throws Exception {
        verify();
        System.out.println("PlayerExperienceChecks: " + assertions + " assertions passed");
    }
}
