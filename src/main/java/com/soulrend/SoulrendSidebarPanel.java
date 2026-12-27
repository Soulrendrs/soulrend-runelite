package com.soulrend;

import static javax.swing.BorderFactory.*;
import static java.util.Collections.*;
import static javax.swing.SwingUtilities.invokeLater;
import static net.runelite.client.ui.ColorScheme.*;
import com.soulrend.SoulrendSidebarDataSource.*;
import java.awt.*;
import java.util.*;
import java.util.List;
import java.util.concurrent.*;
import javax.inject.*;
import javax.swing.*;
import javax.swing.Timer;
import java.awt.event.*;
import javax.swing.plaf.basic.*;
import lombok.extern.slf4j.Slf4j;
import net.runelite.client.ui.*;
import net.runelite.client.util.LinkBrowser;
import net.runelite.client.game.*;

import static com.soulrend.Ui.*;
import static com.soulrend.GlyphIcon.Shape.*;
import static java.awt.Color.WHITE;
import static com.soulrend.SoulrendSidebarPanel.Tab.*;
import static javax.swing.JOptionPane.*;
import static java.awt.BorderLayout.*;
import net.runelite.client.config.ConfigManager;
import java.util.function.*;

/** Native bingo sidebar and account-wide notification inbox. Swing mutations run on the EDT. */
@Slf4j
@Singleton
public class SoulrendSidebarPanel extends PluginPanel {
	/** Auto-refresh cadence while the panel is open. Mirrors the plugin's other polls. */
	static final int POLL_INTERVAL_MS = 15_000;
    static final int LIVE_READ_INTERVAL_MS = 30_000;
    static final int INVALIDATION_COALESCE_MS = 250;


	// Soulrend theme for the interactive widgets: flat dark surfaces with the gold/orange accent the
	// rest of the sidebar (title, bars, links) already uses — default Swing chrome sticks out badly.
	static final Color WIDGET_BG = DARKER_GRAY_COLOR;
	static final Color WIDGET_BORDER = new Color(0x47_47_47);
	// Buttons sit a step above the panel, not sunk below it, so they read as something to press.
	static final Color BUTTON_BG = new Color(0x3a_3a_3a);

	/** Wrap width for the connect-status line so a long notice wraps instead of clipping (tooltip carries full text). */
	static final int STATUS_WRAP_PX = PANEL_WIDTH - 40;


	final SoulrendSidebarDataSource data;

	enum Tab { CLAN, NOTIFICATIONS }
	Tab tab = CLAN;
	final JPanel tabBody = new JPanel(new BorderLayout());
	final SoulrendNotificationPanel notificationPanel;
	final ItemManager items;
	final SkillIconManager skills;
	final JButton refreshButton = new JButton("Refresh");
    final JButton companionBack = new JButton("Back to events");
    CompanionSidebarSession companionSession;
    private boolean legacyChoice;
    private String fallbackToken, fallbackCharacter;
    private boolean companionPreferencesPending;
    private int pendingCompanionClassicId;
    final JButton budgetPilotButton = new JButton("Lower the Better");
    final JLabel budgetPilotStatus = small("", MUTED);
    final JPanel budgetPilotRow = new JPanel(new BorderLayout(0, 3));
    final Timer budgetPilotTimer = new Timer(1000, e -> refreshBudgetPilot());
	final JButton inboxButton = new JButton(new GlyphIcon(BELL, 15));
	long nextNotificationCountAt;

	// Device sign-in (home-native, DeviceSignIn): shown whenever there is no Account Token yet — the
	// main way in, so nobody has to copy a token out of the site.
	final BingoApiClient api;
	final ConfigManager configManager;
	/** RuneLite's shared client-lifetime scheduler — paces the sign-in flow's approval polls. */
	final ScheduledExecutorService executor;
	final JButton signInButton = new JButton("Connect to Soulrend");
	final JButton signInCancel = new JButton("Cancel");
	final JLabel signInExpiry = small("", MUTED);
	final Timer signInTimer = new Timer(1000, e -> updateSignInCountdown());
	final JLabel signInStatus = small("", MUTED);
	final JPanel signInRow = new JPanel(new BorderLayout(0, 2));
	final JLabel signInCode = new JLabel("", SwingConstants.CENTER);
	/** Opens the account menu: Sign out. */
	final JLabel accountMenuLink = new JLabel(new GlyphIcon(ELLIPSIS, 14));
	/**
	 * Between {@link #onActivate} and {@link #onDeactivate}. Off screen, a refresh is skipped outright:
	 * XP bumps, config changes and logins all ask for one, and drawing a panel nobody can see is EDT
	 * time for nothing — opening it refreshes anyway.
	 */
	boolean onScreen;
	boolean signInInFlight;
	volatile DeviceSignIn signIn;
	volatile String connectedWebsiteUser;
	volatile String connectedDeviceName;
	long nextSessionProbeAt;
	boolean probingSession;

	// The logged-in character's row (SoulrendSidebarDataSource.AccountRow) — one quiet line, because almost
	// everyone reading it is the owner: "Tracking X · Not you? ×", "Not tracking X here · Track again",
	// or "X is someone else's · It's mine?". The way out for a sibling or a visitor; × hides the
	// tracking line for that character for good.
	final JLabel accountLabel = small("", MUTED);
	/** The plain tracked account name. */
	final JPanel accountLine = new JPanel();
	JLabel accountName;
	final JLabel accountLink = small("", BRAND_ORANGE);
	final JLabel accountStatus = small("", MUTED);
	final JPanel accountRowPanel = new JPanel(new BorderLayout(4, 2));
	AccountRow shownAccountRow;
	boolean accountActionInFlight;

	final JPanel content = column();

	// Only re-renders while the panel is visible; started on activate, stopped on deactivate.
	final Timer autoRefresh;



	/**
	 * The executor for fetches somebody clicked and is now watching a spinner for — off RuneLite's
	 * single shared thread (see {@link BingoApiClient#interactiveExecutor}).
	 */
	Executor interactive() {
		return api != null ? api.interactiveExecutor() : executor;
	}

	@Inject
	SoulrendSidebarPanel(SoulrendSidebarDataSource dataSource, BingoApiClient apiClient,
		ConfigManager configManager, ScheduledExecutorService executor,
		ItemManager itemManager, SpriteManager spriteManager, SkillIconManager skillIconManager) {
		super(true); // wrap in RuneLite's scroll pane so a long nearest-tiles list scrolls
		this.data = dataSource;
		this.api = apiClient;
		this.notificationPanel = new SoulrendNotificationPanel(this, apiClient);
		this.configManager = configManager;
		this.executor = executor;
		this.items = itemManager;
		this.skills = skillIconManager;

		setLayout(new BorderLayout());
		setBorder(createEmptyBorder(BORDER_OFFSET, BORDER_OFFSET, BORDER_OFFSET, BORDER_OFFSET));
		setBackground(DARK_GRAY_COLOR);

		add(buildHeader(), NORTH);
		SlimScrollBarUI.applyTo(getWrappedPanel());

		tabBody.setBackground(DARK_GRAY_COLOR);
		tabBody.add(content, NORTH);
		add(tabBody, CENTER);

		autoRefresh = new Timer(POLL_INTERVAL_MS, e -> {
			refreshNotificationCountIfDue();
			refreshDeviceSessionIfDue();
			refresh();
		});
		autoRefresh.setCoalesce(true);
        scopedRefreshTimer.setRepeats(false);

		renderLoading();
	}

	JPanel buildHeader() {
		var header = new JPanel(new BorderLayout(0, 8));
		header.setBackground(DARK_GRAY_COLOR);
		header.setBorder(createEmptyBorder(0, 0, 8, 0));

		var title = label("Soulrend", BOLD, BRAND_ORANGE);

		styleFlatButton(refreshButton, WHITE);
		refreshButton.addActionListener(e -> refresh(true));
		// As wide as "Refreshing…" from the start, so the header doesn't shift while it works.
		refreshing(true);
		refreshButton.setPreferredSize(refreshButton.getPreferredSize());
		refreshing(false);

		var titleRow = left(new JPanel(new BorderLayout(6, 0)));
		titleRow.setBackground(DARK_GRAY_COLOR);
		titleRow.add(title, CENTER);
		styleFlatButton(inboxButton, WHITE);
		inboxButton.setBorder(createEmptyBorder(5, 6, 5, 6));
		inboxButton.setToolTipText("Notifications");
		inboxButton.addActionListener(e -> selectTab(tab == NOTIFICATIONS ? CLAN : NOTIFICATIONS));
		var headerActions = new JPanel(new BorderLayout(4, 0));
		headerActions.setBackground(DARK_GRAY_COLOR);
		headerActions.add(inboxButton, WEST);
		headerActions.add(refreshButton, EAST);
		titleRow.add(headerActions, EAST);
		capH(titleRow);

		// Sign-in affordance — visible whenever there is no token (see refreshSignInRow).
		styleFlatButton(signInButton, BRAND_ORANGE);
		signInButton.addActionListener(e -> {
			if (signInInFlight) {
				var flow = signIn;
				if (flow != null && !flow.reopen() && flow.remainingMillis() > 0)
					setSignInStatus("Open " + SetupNudge.SITE_HOST + DeviceSignIn.LINK_PATH + " and enter the code.");
			} else chooseEvidenceConsent();
		});
		styleFlatButton(signInCancel, MUTED);
		signInCancel.addActionListener(e -> cancelSignIn());
		signInCancel.setVisible(false);
		signInExpiry.setVisible(false);
		signInStatus.setVisible(false);
		signInRow.setBackground(DARK_GRAY_COLOR);
		signInRow.add(signInButton, NORTH);
		signInCode.setFont(new Font(Font.MONOSPACED, Font.BOLD, 22));
		signInCode.setForeground(WHITE);
		signInCode.setBackground(DARKER_GRAY_COLOR);
		signInCode.setOpaque(true);
		signInCode.setBorder(createEmptyBorder(8, 6, 8, 6));
		signInCode.putClientProperty("html.disable", Boolean.TRUE);
		signInCode.setVisible(false);
		signInRow.add(signInCode, CENTER);
		var signInFooter = new JPanel(new BorderLayout(4, 2));
		signInFooter.setBackground(DARK_GRAY_COLOR);
		var signInActions = new JPanel(new BorderLayout(4, 0));
		signInActions.setBackground(DARK_GRAY_COLOR);
		signInActions.add(signInExpiry, WEST);
		signInActions.add(signInCancel, EAST);
		signInFooter.add(signInStatus, NORTH);
		signInFooter.add(signInActions, SOUTH);
		signInRow.add(signInFooter, SOUTH);
		left(capH(signInRow)).setVisible(false);

		onClick(accountLink, this::onAccountButton);
		accountStatus.setVisible(false);
		styleLink(accountMenuLink, "Account: Sign out", () -> showAccountMenu(accountMenuLink));
		// One strip for who you are here: the character being tracked on the left, and everything
		// about the sign-in itself behind the ⋯ menu on the right. BorderLayout, not FlowLayout: every
		// label is centred on the same line, where FlowLayout sat the link on its own baseline.
		var accountActions = new JPanel(new BorderLayout(8, 0));
		accountActions.setBackground(DARKER_GRAY_COLOR);
		accountActions.add(accountLink, CENTER);
		accountActions.add(accountMenuLink, EAST);
		accountRowPanel.setBackground(DARKER_GRAY_COLOR);
		accountRowPanel.setBorder(createEmptyBorder(6, 8, 6, 8));
		accountLine.setLayout(new BoxLayout(accountLine, BoxLayout.X_AXIS));
		accountLine.setOpaque(false);
		accountLine.add(accountLabel);
		accountRowPanel.add(accountLine, CENTER);
		accountRowPanel.add(accountActions, EAST);
		accountRowPanel.add(accountStatus, SOUTH);
		left(accountRowPanel).setVisible(false);

		styleFlatButton(budgetPilotButton, BRAND_ORANGE);
        budgetPilotButton.addActionListener(e -> budgetPilotAction());
        budgetPilotRow.setOpaque(false);
        left(budgetPilotRow); // one centred child would push every left-aligned row above it sideways
        budgetPilotRow.add(budgetPilotButton, NORTH);
        budgetPilotRow.add(budgetPilotStatus, SOUTH);
        budgetPilotRow.setVisible(false);
        var top = column();
        styleFlatButton(companionBack, BRAND_ORANGE);
        companionBack.addActionListener(e -> { clearCompatibilityFallback(); legacyChoice = false; refresh(true); });
        companionBack.setVisible(false);
        addAll(top, titleRow, gap(6), signInRow, accountRowPanel, budgetPilotRow, gap(6), companionBack);
		header.add(top, NORTH);

		return header;
	}

	void selectTab(Tab next) {
		tab = next;
		tabBody.removeAll();
		tabBody.add(next == NOTIFICATIONS ? notificationPanel : content, NORTH);
		if (next == NOTIFICATIONS) {
			// "Back to events" above already leads back when the inbox was opened from the companion.
			notificationPanel.showBack(!companionBack.isVisible());
			notificationPanel.refresh(true);
		}
		redraw(tabBody);
	}
	<T> void async(Supplier<T> fetch, Consumer<T> then) {
		interactive().execute(() -> {
			var result = fetch.get();
			invokeLater(() -> then.accept(result));
		});
	}

	// ---- Lifecycle (Activatable) — poll only while the panel is on screen -------------------------

	public void onActivate() {
        refreshBudgetPilot();
        budgetPilotTimer.start();
		onScreen = true;
		if (signInInFlight) {
			updateSignInCountdown();
			signInTimer.start();
		}
		refreshNotificationCountIfDue();
		refreshDeviceSessionIfDue();
		refresh();
		autoRefresh.start();
		observedGainsTimer.start();
	}

	public void onDeactivate() {
        closeCompanion();
        clearCompatibilityFallback();
        legacyChoice = false;
        pendingCompanionClassicId = 0;
        budgetPilotTimer.stop();
        generation++;
        reading = false;
        liveReadPending = false;
        cancelScopedRefresh();
        nextRead = 0;
		onScreen = false;
		signInTimer.stop();
		autoRefresh.stop();
		observedGainsTimer.stop();
	}

    private void refreshBudgetPilot() {
        // The event companion replaces this panel, so it shows the attempt control itself (#1079).
        if (companionSession != null) { budgetPilotRow.setVisible(false); companionSession.refreshPilot(); return; }
        BudgetPilotController pilot = budgetPilot();
        boolean visible = pilot != null;
        budgetPilotRow.setVisible(visible);
        if (visible) {
            budgetPilotButton.setText(pilot.active() || pilot.preparing() ? budgetPilotLabel(pilot) : "Lower the Better");
            budgetPilotStatus.setText(pilot.status());
            budgetPilotStatus.setToolTipText(pilot.status());
            String[] lines = pilot.overlay();
            if (lines != null && !lines[2].isEmpty())
                budgetPilotStatus.setToolTipText("<html>" + lines[2].replace("\n", "<br>") + "</html>");
        }
    }

    /** The attempt recorder, or null when this build, site or session cannot record. */
    BudgetPilotController budgetPilot() {
        return BingoApiClient.STAGING_SITE.equals(BingoApiClient.site()) && !api.needsSignIn()
            ? data.fromPlugin(p -> p.budgetPilot, null) : null;
    }

    String budgetPilotLabel(BudgetPilotController pilot) {
        return pilot.active() ? "Current attempt" : pilot.preparing() ? "Preview options" : "Start attempt";
    }

    /** This panel is off screen while the companion is mounted; dialogs belong to what is showing. */
    private JComponent dialogParent() {
        return companionSession == null ? this : companionSession.component();
    }

    void budgetPilotAction() {
        BudgetPilotController pilot = budgetPilot();
        if (pilot == null) return;
        if (pilot.preparing()) {
            pilot.stop("Preview ended");
            if (JOptionPane.showConfirmDialog(dialogParent(), "Choose an event to record now?", "Preview ended",
                    JOptionPane.YES_NO_OPTION) == JOptionPane.YES_OPTION) chooseBudgetPilot(pilot);
        } else if (pilot.active()) {
            Object[] choices = {"End without kill", "Abandon attempt", "Keep going"};
            int selection = JOptionPane.showOptionDialog(dialogParent(),
                "The attempt ends automatically when the boss dies. Ending it now records no result and still uses one attempt.",
                "Lower the Better", JOptionPane.DEFAULT_OPTION,
                JOptionPane.PLAIN_MESSAGE, null, choices, choices[2]);
            if (selection == 0) pilot.seal();
            else if (selection == 1) pilot.abort();
        } else {
            chooseBudgetPilot(pilot);
        }
        refreshBudgetPilot();
    }

    private void chooseBudgetPilot(BudgetPilotController pilot) {
        try {
            var discovery = BudgetPilotTransport.discovery(api);
            budgetPilotButton.setEnabled(false);
            api.interactiveExecutor().execute(() -> {
                List<BudgetPilotTransport.PilotChoice> choices;
                try {
                    choices = discovery.discover();
                } catch (Exception e) {
                    invokeLater(() -> {
                        budgetPilotButton.setEnabled(true);
                        if (discovery.sameIdentity() && dialogParent().isShowing()) {
                            JOptionPane.showMessageDialog(dialogParent(), "Could not load your competitions. Check your connection.");
                        }
                    });
                    return;
                }
                invokeLater(() -> {
                    budgetPilotButton.setEnabled(true);
                    if (!discovery.sameIdentity() || !dialogParent().isShowing()) return;
                    if (choices.isEmpty()) {
                        JOptionPane.showMessageDialog(dialogParent(), "No live competitions for this character and device.");
                        return;
                    }
                    var choice = (BudgetPilotTransport.PilotChoice) JOptionPane.showInputDialog(dialogParent(),
                        "Starting an attempt sends your inventory and worn equipment (item IDs and quantities), game ticks, boss kill and kill count, character name and your IP address to Soulrend until the boss dies or the attempt ends. No screenshots or other chat are sent. Banking, death, logging out or hopping ends the attempt.",
                        "Start a Lower the Better attempt", JOptionPane.PLAIN_MESSAGE, null,
                        choices.toArray(), choices.get(0));
                    if (choice != null && discovery.sameIdentity()
                            && data.fromPlugin(p -> p.budgetPilot, null) == pilot) {
                        Object[] actions = {"Preview locally", "Start recording", "Cancel"};
                        int selection = JOptionPane.showOptionDialog(dialogParent(),
                            "Preview reads worn items and inventory locally using frozen prices. It uses no attempt. "
                            + "Recording sends the starting worn breakdown and combined holdings until the attempt ends.",
                            "Lower the Better", JOptionPane.DEFAULT_OPTION, JOptionPane.PLAIN_MESSAGE, null, actions, actions[2]);
                        if (!discovery.sameIdentity() || data.fromPlugin(p -> p.budgetPilot, null) != pilot) return;
                        if (selection == 0) pilot.prepare(choice);
                        if (selection == 1) pilot.start(choice);
                    }
                    refreshBudgetPilot();
                });
            });
        } catch (RuntimeException e) {
            budgetPilotButton.setEnabled(true);
            JOptionPane.showMessageDialog(dialogParent(), "Sign into staging on a linked character and try again.");
        }
    }

	// ---- Device sign-in (DeviceSignIn) ------------------------------------------------------

	/**
	 * Show the Sign-in button whenever there is no Account Token — and say where it will connect.
	 *
	 * The destination is stated BEFORE the click: nothing is sent to it until then, and pressing the
	 * button is the member explicitly choosing to connect.
	 */
	void refreshSignInRow() {
		inboxButton.setEnabled(!api.needsSignIn());
		if (signInInFlight) return;
		var signedOut = api.needsSignIn();
		boolean review = !signedOut && !evidenceConsentReviewed();
		signInButton.setText(review ? "Review screenshot privacy" : "Connect to Soulrend");
		signInRow.setVisible(signedOut || review);
		if (review) setSignInStatus("Automatic evidence is paused until you choose.");
		else if (signedOut && !signInStatus.isVisible()) setSignInStatus("Connects to " + SetupNudge.SITE_HOST + ".");
		redraw(signInRow);
	}

	/** Stop polling on cancel or shutdown. Ignore callbacks already queued by the old flow. */
	void cancelSignIn() {
		var flow = signIn;
		if (flow == null) return;
		flow.cancel();
		Runnable reset = () -> {
			if (signIn != flow) return;
			resetSignInControls();
			setSignInStatus("");
			refreshSignInRow();
		};
		if (SwingUtilities.isEventDispatchThread()) reset.run();
		else invokeLater(reset);
	}

	private void resetSignInControls() {
		signIn = null;
		signInInFlight = false;
		signInTimer.stop();
		signInButton.setEnabled(true);
		signInCancel.setVisible(false);
		signInExpiry.setVisible(false);
		showSignInCode("");
	}

	private void updateSignInCountdown() {
		var flow = signIn;
		if (!signInInFlight || flow == null || !signInCode.isVisible()) return;
		long seconds = (flow.remainingMillis() + 999) / 1000;
		signInButton.setEnabled(seconds > 0);
		signInExpiry.setText(String.format(Locale.ROOT, "Expires in %02d:%02d", seconds / 60, seconds % 60));
		signInExpiry.setVisible(true);
	}

	/** Detect true remote revocation without treating temporary network failures as logout.
	 * Only invoked on the visible sidebar; network work stays off the EDT. */
	void refreshDeviceSessionIfDue() {
		if (!onScreen || signInInFlight || api.needsSignIn() || api.accountPaused || probingSession) return;
		long now = System.currentTimeMillis();
		if (now < nextSessionProbeAt) return;
		nextSessionProbeAt = now + 60_000L;
		String token = api.playerToken;
		probingSession = true;
		interactive().execute(() -> {
			BingoApiClient.SessionProbe probe = api.probeSession(token);
			invokeLater(() -> {
				probingSession = false;
				if (!Objects.equals(token, api.playerToken) || !onScreen) return;
				if (probe != null && !probe.authorized) {
					connectedWebsiteUser = null;
					connectedDeviceName = null;
					setToken("");
					setSignInStatus("Session expired or revoked. Connect again.");
					refreshSignInRow();
					refreshAccountRow();
				} else if (probe != null && probe.identity != null &&
					probe.identity.username != null) {
					String user = probe.identity.username;
					String name = probe.identity.device != null ? probe.identity.device.name : null;
					if (!Objects.equals(connectedWebsiteUser, user) ||
						!Objects.equals(connectedDeviceName, name)) {
						connectedWebsiteUser = user;
						connectedDeviceName = name;
						refreshAccountRow();
					}
				}
			});
		});
	}

	/** Account-wide unread badge, polled at most once per minute while the sidebar is visible. */
	void refreshNotificationCountIfDue() {
		if (!onScreen || api.needsSignIn() || api.accountPaused) return;
		long now = System.currentTimeMillis();
		if (now < nextNotificationCountAt) return;
		nextNotificationCountAt = now + 60_000L;
		String token = api.playerToken;
        async(api::notificationCount, result -> {
            if (onScreen && !api.needsSignIn() && Objects.equals(token, api.playerToken) && result != null)
				notificationPanel.updateCount(result.unread_count);
		});
	}

	void notificationCountChanged(int unread) {
		var badge = unread > 99 ? "99+" : String.valueOf(unread);
		var tip = unread > 0 ? "Notifications: " + badge + " unread" : "Notifications";
		inboxButton.setToolTipText(tip);
        if (companionSession != null) companionSession.notificationCount(unread);
	}

	boolean evidenceConsentReviewed() {
		return configManager != null && EvidenceConsent.reviewed(api.playerToken,
			configManager.getConfiguration(SoulrendBuild.CONFIG_GROUP, EvidenceConsent.KEY));
	}

	/** One explicit choice. Closing or cancelling never enables evidence or starts a connection. */
	void chooseEvidenceConsent() {
		if (signInInFlight || configManager == null) return;
		boolean connecting = api.needsSignIn();
		String token = api.playerToken;
		Object[] options = {"Enable", "Cancel", "Disable screenshots"};
		String message = "Sends bingo screenshots, activity and your IP address to " + SoulrendBuild.SITE_HOST + ", "
			+ "a third-party server not controlled or verified by RuneLite. Public and clan chat may be visible.";
		int choice = showOptionDialog(companionSession == null ? this : companionSession.component(), message,
			connecting ? "Connect to Soulrend" : "Automatic evidence",
			DEFAULT_OPTION, PLAIN_MESSAGE, null, options, options[1]);
		if (choice != 0 && choice != 2) return;
		if (connecting) {
			if (api.needsSignIn()) startSignIn(choice == 0);
		} else if (Objects.equals(token, api.playerToken) && !api.needsSignIn()) {
			saveEvidenceChoice(token, choice == 0);
			refreshSignInRow();
		}
	}

	/** Apply a decision only to the session for which it was made. Set the switch last. */
	void saveEvidenceChoice(String token, boolean enable) {
		if (token == null || token.isBlank()
			|| !token.equals(configManager.getConfiguration(SoulrendBuild.CONFIG_GROUP, "playerToken"))) return;
		configManager.setConfiguration(SoulrendBuild.CONFIG_GROUP, "automaticEvidence", false);
		configManager.setConfiguration(SoulrendBuild.CONFIG_GROUP, EvidenceConsent.KEY, EvidenceConsent.freshMarker(token));
		if (enable && EvidenceConsent.reviewed(token, configManager.getConfiguration(SoulrendBuild.CONFIG_GROUP, EvidenceConsent.KEY)))
			configManager.setConfiguration(SoulrendBuild.CONFIG_GROUP, "automaticEvidence", true);
	}

	/** Run the device sign-in (async, every step on the shared executor); on success store the token —
	 * onConfigChanged does the rest. Callbacks arrive off the EDT, so they marshal via invokeLater. */
	void startSignIn(boolean enableEvidence) {
		if (signInInFlight) return;
		signInInFlight = true;
		signInButton.setEnabled(false);
		signInCancel.setVisible(true);
		setSignInStatus("Starting…");

		var flow = new DeviceSignIn(api, executor);
		signIn = flow;
		flow.run(
			line -> invokeLater(() -> {
				if (signIn == flow && !flow.cancelled) setSignInStatus(line);
			}),
			code -> invokeLater(() -> {
				if (signIn != flow || flow.cancelled) return;
				showSignInCode(code);
				signInButton.setText("Reopen login page");
				updateSignInCountdown();
				if (onScreen) signInTimer.start();
			}),
			result -> invokeLater(() -> {
				if (signIn != flow || flow.cancelled) return;
				resetSignInControls();
				if (result.outcome == DeviceSignIn.Outcome.SIGNED_IN) {
					// Storing the token fires the plugin's onConfigChanged → client reconfigure,
					// identity stamp + greet, and a sidebar refresh.
					configManager.setConfiguration(SoulrendBuild.CONFIG_GROUP, "automaticEvidence", false);
					setToken(result.token);
					saveEvidenceChoice(result.token, enableEvidence);

					// Read it straight back. A signed-in-but-empty config is the one failure mode a
					// member can't diagnose: the site says they approved, the panel keeps asking them
					// to sign in, and nothing explains why. It happens when the config write doesn't
					// take — a synced RuneLite profile clobbered by a second client, most often — and
					// it MUST NOT look like the sign-in itself failed. Explain what happened.
					var stored = configManager.getConfiguration(SoulrendBuild.CONFIG_GROUP, "playerToken");
					if (!Objects.equals(result.token, stored)) {
						log.warn("Token did not persist");
						setSignInStatus("Connected, but RuneLite did not save your session. Reconnect or check RuneLite profile settings.");
					} else {
						setSignInStatus("");
						// Verify the connected website user without putting credentials in the UI.
						interactive().execute(() -> {
							var identity = api.identityForToken(result.token);
							if (identity != null && identity.username != null)
								invokeLater(() -> {
									if (result.token.equals(configManager.getConfiguration(SoulrendBuild.CONFIG_GROUP, "playerToken"))) {
										connectedWebsiteUser = identity.username;
										connectedDeviceName = identity.device != null ? identity.device.name : null;
										refreshAccountRow();
									}
								});
						});
					}
				}
				refreshSignInRow();
				refresh();
			}));
	}

	/** A small orange link that runs {@code action}. */
	static JLabel styleLink(JLabel link, String tooltip, Runnable action) {
		link.setFont(SMALL);
		link.setForeground(BRAND_ORANGE);
		link.setToolTipText(tooltip);
		return onClick(link, action);
	}

	void setToken(String token) {
		configManager.setConfiguration(SoulrendBuild.CONFIG_GROUP, "playerToken", token);
	}

	void showAccountMenu(Component anchor) {
		var menu = new JPopupMenu();
		if (shownAccountRow != null && shownAccountRow.state == AccountRow.State.TRACKING)
			item(menu, "Pause tracking on this computer…", null, this::onAccountButton);
		item(menu, "Sign out…", null, this::signOut);
		menu.show(anchor, 0, anchor.getHeight());
	}

	static void item(JPopupMenu menu, String text, String tip, Runnable action) {
		var item = new JMenuItem(text);
		item.setToolTipText(tip);
		item.addActionListener(e -> action.run());
		menu.add(item);
	}

	void signOut() {
		if (showConfirmDialog(this, "Sign this computer out of Soulrend? Tracking stops until you sign in again.",
			"Soulrend", OK_CANCEL_OPTION, PLAIN_MESSAGE) != OK_OPTION) return;
		if (api != null) api.revokeToken();
		connectedWebsiteUser = null;
		connectedDeviceName = null;
		// Clearing the token fires onConfigChanged, which drops the session state (configureApiClient).
		configManager.setConfiguration(SoulrendBuild.CONFIG_GROUP, "automaticEvidence", false);
		configManager.unsetConfiguration(SoulrendBuild.CONFIG_GROUP, EvidenceConsent.KEY);
		setToken("");
		refreshSignInRow();
		refresh();
	}

	private void showSignInCode(String code) {
		signInCode.setText(code);
		signInCode.setVisible(!code.isEmpty());
		capH(signInRow).revalidate();
	}

	/** Instructions and errors shown below the approval code. */
	void setSignInStatus(String text) {
		var show = setStatus(signInStatus, text, signInRow);
		signInStatus.setToolTipText(show ? text : null);
		signInRow.repaint();
	}

	// ---- The logged-in character's account row -----------------------------------------------------

	void refreshAccountRow() {
		var row = data.accountRow();
		var changed = shownAccountRow == null || row == null
			|| shownAccountRow.state != row.state || !shownAccountRow.rsn.equals(row.rsn);
		shownAccountRow = row;
		// Shown whenever this computer is signed in — it is also where Sign out lives.
		accountRowPanel.setVisible(!api.needsSignIn());
		if (BingoApiClient.knownSite() &&
			(row == null || row.state == AccountRow.State.TRACKING)) {
			String website = connectedWebsiteUser == null ? "Soulrend account connected"
				: "Soulrend account: <b>" + esc(connectedWebsiteUser) + "</b>";
			String device = connectedDeviceName == null ? "RuneLite device" : connectedDeviceName;
			setAccountLabel(website, device + " is authorized to use your Soulrend website account.", false);
			accountLink.setVisible(false);
			if (changed && !accountActionInFlight) setAccountStatus("");
			redraw(capH(accountRowPanel));
			return;
		}
		if (row == null) {
			setAccountLabel(connectedWebsiteUser == null ? "Completing Soulrend connection…" :
				"Connected as <b>" + esc(connectedWebsiteUser) + "</b>" +
				(connectedDeviceName == null ? "" : " · " + esc(connectedDeviceName)),
				"Connected to Soulrend. Event tracking is not available yet.", false);
			accountLink.setVisible(false);
			setAccountStatus("");
			accountRowPanel.repaint();
			return;
		}
		if (changed && !accountActionInFlight) setAccountStatus("");
		var name = esc(row.rsn);
		// Everyday state (TRACKING): nothing to decide, so the action lives in the Account menu.
		String link = null;
		switch (row.state) {
			case PAUSED:
				setAccountLabel("Not tracking <b>" + name + "</b> on this computer", row.rsn + " is marked Not my account here — nothing is sent for it.", true);
				link = "Track again";
				break;
			case OTHER:
				setAccountLabel("<b>" + name + "</b> is linked to another Soulrend account", row.rsn + " is linked to another Soulrend account, so nothing is tracked for you.", true);
				link = "It's mine?";
				break;
			default:
				setAccountLabel("Tracking&nbsp;", "Tracking " + row.rsn + " for your Soulrend account.", false);
				showAccountName(row.rsn);
		}
		if (link != null) accountLink.setText(link);
		accountLink.setVisible(link != null);
		accountLink.setEnabled(!accountActionInFlight);
		redraw(capH(accountRowPanel));
	}

	void onAccountButton() {
		var row = shownAccountRow;
		if (row == null || accountActionInFlight) return;
		AccountRow.Action action;
		String question;
		switch (row.state) {
			case PAUSED:
				action = AccountRow.Action.TRACK_AGAIN;
				question = null; // undoing is harmless — no confirm
				break;
			case OTHER:
				action = AccountRow.Action.DISPUTE;
				question = "Manage character ownership on the Soulrend website or contact staff.";
				break;
			default:
				action = AccountRow.Action.NOT_MINE;
				question = "Stop tracking " + row.rsn + " on this computer?\n\n"
					+ "Your website account links are unchanged. You can resume tracking from this panel.";
				break;
		}
		if (question != null && showConfirmDialog(this, question, "Soulrend",
			OK_CANCEL_OPTION, QUESTION_MESSAGE) != OK_OPTION) {
			return;
		}
		accountActionInFlight = true;
		accountLink.setEnabled(false);
		setAccountStatus("Working…");
		data.accountAction(action, outcome -> invokeLater(() -> {
			accountActionInFlight = false;
			refreshAccountRow();
			setAccountStatus(outcome);
			refresh();
		}));
	}

	/** Render the tracked account name without cosmetic tiers or icons. */
	void showAccountName(String rsn) {
		var l = new JLabel(rsn);
		l.setFont(accountLabel.getFont().deriveFont(Font.BOLD));
		l.setForeground(WHITE);
		l.setToolTipText(accountLabel.getToolTipText());
		accountName = l;
		accountLine.add(l);
		accountLine.revalidate();
	}

	/** Room the label leaves for the link (and ⋯) to its right. */
	static final int ACCOUNT_LINK_ROOM_PX = 72;

	/**
	 * The everyday "Tracking X" stays one quiet line (a long name is clipped; the tooltip has it all).
	 * The rare states that ask for a decision wrap instead, so they're read in full.
	 */
	void setAccountLabel(String html, String tooltip, boolean wrap) {
		if (accountName != null) {
			accountLine.remove(accountName);
			accountName = null;
		}
		accountLabel.setText(wrap
			? wrapHtml(html, STATUS_WRAP_PX - ACCOUNT_LINK_ROOM_PX)
			: "<html><nobr>" + html + "</nobr></html>");
		accountLabel.setToolTipText(tooltip);
	}

	void setAccountStatus(String text) {
		setStatus(accountStatus, text, accountRowPanel);
	}

	/**
	 * A status line under a control, wrapped as HTML so a long line breaks instead of being clipped at
	 * the edge of a narrow sidebar, and hidden while empty. The row holding it is re-capped on every
	 * change: capped once at construction, while the line was hidden, it could never grow to fit it.
	 */
	static boolean setStatus(JLabel status, String text, JPanel row) {
		var plain = text == null ? "" : text;
		var show = !plain.isEmpty();
		status.setText(show ? wrapHtml(esc(plain), STATUS_WRAP_PX) : "");
		status.setVisible(show);
		capH(row).revalidate();
		return show;
	}


	// ---- Refresh flow -----------------------------------------------------------------------------

	/**
	 * Forget everything on screen, because it belongs to a site or an account we are no longer using.
	 *
	 * <p>Called the moment the token changes. Without it the panel kept rendering the
	 * previous clan's events, board and roster until a fetch against the NEW credentials succeeded —
	 * which is indefinitely when the new ones are wrong, so the member sits looking at a clan they
	 * just left and reasonably concludes the change didn't take.
	 */
	void clearForCredentialChange() {
        closeCompanion();
        legacyChoice = false;
        pendingCompanionClassicId = 0;
        nextNotificationCountAt = 0;
		generation++;
		reading = false;
		liveReadPending = false;
        cancelScopedRefresh();
		nextRead = 0;
		lastBingoRenderKey = null;
		if (tab != CLAN) selectTab(CLAN);
		setSignInStatus("");
		refreshSignInRow();
		renderLoading();
	}

	/** Ask again: the clan picker and sign-in state from the config the plugin holds, the tab from the site. */
	void refresh() {
		refresh(false);
	}


	/**
	 * The plugin's config re-read happens off the EDT (so a fetch never holds the panel), then the
	 * picker and strip redraw from it and the Clan tab asks the site. A burst of repaints — config,
	 * hello, a login — asks the site once; a click on Refresh always asks.
	 */
	int selectedEvent;
    long nextRead;
    private boolean liveReadPending;
    private String refreshToken, refreshCharacter;
    final Timer scopedRefreshTimer = new Timer(INVALIDATION_COALESCE_MS, e -> runScopedRefresh());
    int retrySeconds = 30;
    String panelToken, panelCharacter;
    long generation;
    boolean reading;
    private boolean caReminderDismissed;
    private boolean planningWriteInFlight;
    private String objectiveSearch = "", objectiveStatus = "All", objectiveType = "All";
    private JLabel eventCountdown;
    private long eventStartEpoch;

    static boolean matchesObjective(BingoApiClient.BoardTile tile, String search, String status, String type) {
        if (!visibleBingoTile(tile)) return false;
        String kind = tile.objective_type == null ? "manual" : tile.objective_type;
        String state = tile.credited ? "Completed" : "pending".equals(tile.status) ? "Pending" : "rejected".equals(tile.status) ? "Rejected" : "Open";
        return tile.name.toLowerCase(Locale.ROOT).contains(search.strip().toLowerCase(Locale.ROOT))
            && ("All".equals(status) || state.equals(status))
            && ("All".equals(type) || kind.equals(type));
    }

    static double completionRatio(BingoApiClient.BoardTile tile) {
        if (!visibleBingoTile(tile) || tile.credited || "pending".equals(tile.status)
            || tile.target_amount == null || tile.target_amount <= 0) return -1;
        Long value = "solo".equals(tile.scope) ? tile.personal_amount : tile.value_amount;
        return value == null ? -1 : Math.max(0, Math.min(1, (double) value / tile.target_amount));
    }

    static String countdownText(long start, long now) {
        long seconds = Math.max(0, start - now);
        if (seconds == 0) return "Scheduled start reached";
        return String.format(Locale.ROOT, "Starts in %dd %02dh %02dm %02ds",
            seconds / 86400, seconds / 3600 % 24, seconds / 60 % 60, seconds % 60);
    }

    private void updateEventCountdown() {
        if (eventCountdown != null && eventStartEpoch > 0) {
            eventCountdown.setText(countdownText(eventStartEpoch, System.currentTimeMillis() / 1000));
        }
    }
    private final Map<Integer, Icon> objectiveItems = BingoApiClient.capped(64, true);
    String lastBingoRenderKey;
    private final Map<JLabel, BingoApiClient.BoardTile> observedRows = new LinkedHashMap<>();
    private JLabel sessionStatsLabel;
    private final Map<JLabel, Integer> queuedRows = new LinkedHashMap<>();
    private final Timer observedGainsTimer = new Timer(1000, e -> refreshObservedGains());

    /** Prefer the active bingo, but retain an explicit choice while it is eligible. */
    static BingoApiClient.EventSummary selectBingoEvent(List<BingoApiClient.EventSummary> events, int selected) {
        if (events == null || events.isEmpty()) return null;
        for (var event : events) if (event.id == selected) return event;
        for (var event : events) if ("active".equals(event.status)) return event;
        return events.get(0);
    }

    void readBingos(boolean manual) {
        if (companionSession != null) { companionSession.refresh(manual); return; }
        String token = api.playerToken;
        String character = data.myRsn();
        boolean tokenChanged = !Objects.equals(token, panelToken);
        if (tokenChanged || !Objects.equals(character, panelCharacter)) {
            generation++;
            reading = false;
            liveReadPending = false;
            selectedEvent = 0;
            caReminderDismissed = false;
            objectiveSearch = "";
            objectiveStatus = objectiveType = "All";
            eventCountdown = null;
            nextRead = 0;
            panelToken = token;
            panelCharacter = character;
            lastBingoRenderKey = null;
            observedRows.clear();
                queuedRows.clear();
            if (tokenChanged) {
                connectedWebsiteUser = null;
                connectedDeviceName = null;
            }
            renderLoading();
        }
        refreshSignInRow();
        refreshAccountRow();
        if (api.needsSignIn()) { setContent(firstRunCard()); return; }
        if (character == null) {
            setContent(boardText("Enter the game to see events for your RuneScape character."));
            return;
        }
        if (api.isAccountPaused()) { setContent(boardText("Paused for this character")); return; }
        if (pendingCompanionClassicId > 0) {
            selectedEvent = pendingCompanionClassicId;
            pendingCompanionClassicId = 0;
            caReminderDismissed = false;
        }
        if (reading || (!manual && System.currentTimeMillis() < nextRead)) return;
        long version = ++generation;
        long readStartedAt = System.currentTimeMillis();
        int selected = selectedEvent;
        reading = true;
        interactive().execute(() -> {
            var list = api.bingoEvents(token, character, true);
            var event = selectBingoEvent(list == null ? null : list.events, selected);
            var board = event == null ? null : api.bingoRead("/" + event.id + "/board?view=planning", token, character, BingoApiClient.TeamBoard.class);
            invokeLater(() -> {
                if (generation != version) return;
                reading = false;
                if (!onScreen || !Objects.equals(token, api.playerToken) || !Objects.equals(character, data.myRsn()) || api.isAccountPaused()) {
                    liveReadPending = false;
                    return;
                }
                if (liveReadPending) {
                    // Coalesce a frame received during this read; do not paint a
                    // response that may predate the membership/board change.
                    liveReadPending = false;
                    nextRead = 0;
                    readBingos(false);
                    return;
                }
                var rows = column();
                var account = new JPanel(new BorderLayout(4, 0));
                account.setOpaque(false);
                var characterLabel = small("Playing as " + character, BINGO_TEXT);
                characterLabel.setToolTipText(character);
                account.add(characterLabel, CENTER);
                var sounds = flatButton("", "Bingo notification sounds", BINGO_TEXT, () ->
                    showMessageDialog(this, buildBingoSoundControls(), "Bingo notification sounds", PLAIN_MESSAGE));
                sounds.setIcon(new GlyphIcon(GEAR, 13));
                sounds.getAccessibleContext().setAccessibleName("Bingo notification sounds");
                account.add(sounds, EAST);
                rows.add(left(capH(account)));
                boolean failed = list == null || list.events == null || (event != null && board == null);
                retrySeconds = failed ? Math.min(240, retrySeconds * 2) : 30;
                // Base healthy polling on request start, not response completion.
                // A 15s Swing timer plus a completion-based 30s gate could
                // otherwise defer a healthy read to the next (45s) timer tick.
                nextRead = failed ? System.currentTimeMillis() + retrySeconds * 1000L
                    : readStartedAt + healthyReadInterval(data.liveBingoUpdates());
                int resolvedEvent = event == null ? 0 : event.id;
                if (!failed && selectedEvent != resolvedEvent) {
                    caReminderDismissed = false;
                }
                selectedEvent = resolvedEvent;
                // Keep the existing Swing cards in place when polling returns unchanged data.
                // The key includes the selected board and its authorized server projection.
                String renderKey = api.gson.toJson(list) + "|" + selectedEvent + "|" + api.gson.toJson(board)
                    + "|" + data.pinnedTiles(selectedEvent);
                if (!manual && Objects.equals(renderKey, lastBingoRenderKey)) return;
                lastBingoRenderKey = renderKey;
                observedRows.clear();
                queuedRows.clear();
                sessionStatsLabel = null;
                eventCountdown = null;
                if (list == null || list.events == null) {
                    rows.add(boardText(api.lastBingoHttpStatus == 401
                        ? "Soulrend session expired or revoked. Sign out and connect again."
                        : "Unable to load events — check your connection or reconnect to Soulrend"));
                }
                else {
                    connectedWebsiteUser = list.username;
                    refreshAccountRow();
                    sessionStatsLabel = left(small("", MUTED));
                    sessionStatsLabel.setToolTipText("Local session observations only; not bingo score.");
                    rows.add(sessionStatsLabel);
                    if (list.events.isEmpty()) {
                        if (list.rename_check_available) {
                            rows.add(boardText("Character not verified yet. If you changed your name, approve it on Wise Old Man. Soulrend will check again automatically."));
                        } else if (list.registration_events == null || list.registration_events.isEmpty()) {
                            rows.add(boardText(budgetPilotRow.isVisible()
                                ? "No eligible events in this list. Check Lower the Better above for capture pilots."
                                : "No eligible events for this character."));
                        }
                    }
                    for (var e : list.events) {
                        if (e.id == selectedEvent) {
                            var hero = bingoCard(BINGO_GOLD);
                            hero.add(boardText("active".equals(e.status) ? "LIVE BINGO" : "UPCOMING BINGO", SMALL, BINGO_GOLD));
                            hero.add(boardText(e.name, BOLD, WHITE));
                            if (e.team != null) hero.add(boardText(e.team, SMALL, BINGO_TEXT));
                            if ("upcoming".equals(e.status) && e.start_at_epoch > 0) {
                                eventStartEpoch = e.start_at_epoch;
                                eventCountdown = left(small("", BINGO_GOLD));
                                updateEventCountdown();
                                hero.add(eventCountdown);
                                if (e.board_release_at_epoch != null && e.board_release_at_epoch > 0) {
                                    String releaseTime = java.time.format.DateTimeFormatter.ofLocalizedDateTime(java.time.format.FormatStyle.MEDIUM, java.time.format.FormatStyle.SHORT)
                                        .withZone(java.time.ZoneId.systemDefault()).format(java.time.Instant.ofEpochSecond(e.board_release_at_epoch));
                                    hero.add(boardText("Board release: " + releaseTime, SMALL, BINGO_TEXT));
                                }
                            }
                            if (e.prize_pool_gp != null) hero.add(boardText("Prize pool: "
                                + java.text.NumberFormat.getIntegerInstance().format(e.prize_pool_gp) + " GP", SMALL, BINGO_GOLD));
                            rows.add(hero);
                        } else {
                            rows.add(fullWidthButton(Ui.plainText(e.name),
                                "active".equals(e.status) ? "Switch to live bingo" : "View upcoming bingo", () -> {
                                    if (reading) return;
                                    selectedEvent = e.id;
                                    caReminderDismissed = false;
                                    observedRows.clear();
                queuedRows.clear();
                                    renderLoading();
                                    readBingos(true);
                                }));
                        }
                    }
                    if (event != null) {
                        rows.add(Box.createVerticalStrut(6));
                        if (board == null) rows.add(boardText("Board unavailable"));
                        else {
                            if (board.progress != null || board.captain != null) {
                                var overview = bingoCard(BINGO_PURPLE);
                                if (board.progress != null) {
                                    var progress = board.progress;
                                    overview.add(boardText("Team objectives", BOLD, WHITE));
                                    if (progress.main_total != null && progress.main_completed != null
                                        && progress.main_total > 0) {
                                        overview.add(boardText(progress.main_completed + " / " + progress.main_total
                                            + " main objectives cleared", SMALL, BINGO_TEXT));
                                        overview.add(bingoMeter(progress.main_completed, progress.main_total, BINGO_GREEN));
                                    } else {
                                        overview.add(boardText(progress.completed + " cleared · "
                                            + progress.visible + " listed", SMALL, BINGO_TEXT));
                                    }
                                    int open = Math.max(0, progress.visible - progress.completed);
                                    overview.add(boardText(open == 0 ? "Every visible objective is cleared"
                                        : open + (open == 1 ? " visible objective" : " visible objectives") + " still open", SMALL, BINGO_TEXT));
                                }
                                if (board.captain != null) overview.add(boardText("Captain: " + board.captain, SMALL, BINGO_TEXT));
                                rows.add(overview);
                            }
                            if (board.highlights != null && !board.highlights.isEmpty()) {
                                var highlights = bingoCard(BINGO_GOLD);
                                highlights.add(boardText("Team highlights", BOLD, WHITE));
                                for (var highlight : board.highlights) {
                                    if (highlight == null || highlight.name == null) continue;
                                    highlights.add(boardText(highlight.name + (highlight.contributor == null
                                        ? "" : " · " + highlight.contributor), SMALL, BINGO_TEXT));
                                }
                                rows.add(gap(6));
                                rows.add(highlights);
                            }
                            if ("upcoming".equals(event.status) && board.prestart_tiles != null
                                    && !board.prestart_tiles.isEmpty() && data.canTrackTiles(event.id, true)) {
                                var prestart = bingoCard(BINGO_GOLD);
                                prestart.add(boardText("Pin a board position", BOLD, WHITE));
                                boolean released = board.prestart_tiles.stream().anyMatch(tile -> tile != null && tile.name != null && !tile.name.isBlank());
                                prestart.add(boardText(released ? "Released objectives can be pinned for planning. No credit before start."
                                    : "Objective names remain hidden until the board is released.", SMALL, BINGO_TEXT));
                                var positions = new JComboBox<BingoApiClient.PrestartTile>(
                                    board.prestart_tiles.toArray(new BingoApiClient.PrestartTile[0]));
                                prestart.add(left(capH(positions)));
                                var pin = flatButton("Pin / unpin", "Toggle the selected board position", BINGO_GOLD, () -> {
                                    var position = (BingoApiClient.PrestartTile) positions.getSelectedItem();
                                    if (position == null || selectedEvent != event.id || !Objects.equals(token, api.playerToken)
                                            || !Objects.equals(character, data.myRsn()) || api.isAccountPaused()) return;
                                    data.setTileTracked(event.id, position.id, !data.pinnedTiles(event.id).contains(position.id));
                                    readBingos(true);
                                });
                                prestart.add(left(pin));
                                for (var position : board.prestart_tiles) {
                                    if (data.pinnedTiles(event.id).contains(position.id))
                                        prestart.add(boardText("Pinned: #" + position.number, SMALL, BINGO_TEXT));
                                }
                                rows.add(prestart);
                            }
                            if (board.tiles != null && !board.tiles.isEmpty()) {
                                var available = board.tiles.stream()
                                    .filter(SoulrendSidebarPanel::visibleBingoTile)
                                    .collect(java.util.stream.Collectors.toList());
                                rows.add(gap(8));
                                if (available.isEmpty()) rows.add(boardText("No objectives available yet"));
                                if (available.stream().anyMatch(SoulrendSidebarPanel::visibleCombatAchievement)) {
                                    rows.add(combatAchievementReminder(available.stream()
                                        .anyMatch(tile -> visibleCombatAchievement(tile) && tile.allow_repeat)));
                                }
                                boolean linked = "active".equals(event.status) && character != null
                                    && event.characters != null && event.characters.stream().anyMatch(rsn -> Rsn.same(rsn, character));
                                var nearest = available.stream().filter(t -> completionRatio(t) > 0)
                                    .sorted(Comparator.comparingDouble(SoulrendSidebarPanel::completionRatio).reversed()
                                        .thenComparingInt(t -> t.id)).limit(3).collect(java.util.stream.Collectors.toList());
                                if (!nearest.isEmpty()) {
                                    var next = bingoCard(BINGO_GOLD);
                                    next.add(boardText("Up next", BOLD, WHITE));
                                    for (var tile : nearest) {
                                        next.add(boardText(tile.name + " · " + Math.round(completionRatio(tile) * 100) + "%", SMALL, BINGO_TEXT));
                                    }
                                    rows.add(next);
                                }
                                var search = new JTextField(objectiveSearch);
                                search.getAccessibleContext().setAccessibleName("Search objectives by name");
                                rows.add(boardText("Search objectives", SMALL, BINGO_TEXT));
                                rows.add(left(capH(search)));
                                var statuses = new JComboBox<>(new String[]{"All", "Open", "Pending", "Rejected", "Completed"});
                                statuses.getAccessibleContext().setAccessibleName("Objective status");
                                statuses.setSelectedItem(objectiveStatus);
                                var kinds = new TreeSet<String>();
                                for (var tile : available) kinds.add(tile.objective_type == null ? "manual" : tile.objective_type);
                                var types = new JComboBox<String>();
                                types.addItem("All");
                                kinds.forEach(types::addItem);
                                if (!kinds.contains(objectiveType)) objectiveType = "All";
                                types.setSelectedItem(objectiveType);
                                types.getAccessibleContext().setAccessibleName("Objective type");
                                var filters = left(new JPanel(new GridLayout(2, 2, 6, 2)));
                                filters.setOpaque(false);
                                addAll(filters, small("Status", BINGO_TEXT), small("Type", BINGO_TEXT), statuses, types);
                                rows.add(gap(4));
                                rows.add(capH(filters));
                                var objectiveCards = new LinkedHashMap<BingoApiClient.BoardTile, JPanel>();
                                for (var tile : available) {
                                    var accent = "pending".equals(tile.status) ? BINGO_GOLD : tile.credited ? BINGO_GREEN
                                        : "rejected".equals(tile.status) ? BINGO_RED : "expired".equals(tile.status) ? MUTED : BINGO_PURPLE;
                                    var card = bingoCard(accent);
                                    card.add(objectiveHeading(tile));
                                    String status = bingoStatus(tile);
                                    String scope = "solo".equals(tile.scope) ? "Solo" : "Team";
                                    addBingoProgress(card, tile, status, scope, accent);
                                    // Two per row: one button per line made every card twice as tall.
                                    var actions = new ArrayList<JButton>();
                                    boolean open = !tile.credited && !"expired".equals(tile.status);
                                    actions.add(flatButton("Details", tile.name, BINGO_TEXT,
                                        () -> showObjectiveDetails(tile, status, scope)));
                                    if (tile.assignments != null && !tile.assignments.isEmpty()) {
                                        var working = tile.assignments.stream().filter(x -> "working".equals(x.intention))
                                            .map(x -> x.name).filter(Objects::nonNull).collect(java.util.stream.Collectors.joining(", "));
                                        if (!working.isEmpty()) card.add(boardText("Working: " + working, SMALL, BINGO_TEXT));
                                    }
                                    if (linked && board.plan_editable && board.plan_revision != null && open && tile.id > 0) {
                                        boolean mine = tile.assignments != null && tile.assignments.stream()
                                            .anyMatch(x -> x.mine && "working".equals(x.intention));
                                        actions.add(flatButton(mine ? "Unclaim" : "Claim",
                                            "Update your own intention in Team plan", BINGO_GOLD,
                                            () -> writePlan(event.id, token, character, Map.of(
                                                "revision", board.plan_revision, "tile_id", tile.id,
                                                "action", "intent", "intention", mine ? "remove" : "working"))));
                                        actions.add(flatButton("Add note", "Visible only to your event team", BINGO_TEXT,
                                            () -> addPlanningNote(event.id, token, character, board.plan_revision, tile.id)));
                                    }
                                    if (linked && tile.id > 0 && data.canTrackTiles(event.id, false)) {
                                        boolean pinned = data.pinnedTiles(event.id).contains(tile.id);
                                        if (pinned || open) {
                                            actions.add(flatButton(pinned ? "Unpin" : "Pin",
                                                "Show this objective in a movable in-game overlay", BINGO_GOLD, () -> {
                                                    if (!Objects.equals(token, api.playerToken)
                                                        || !Objects.equals(character, data.myRsn()) || api.isAccountPaused()) return;
                                                    data.setTileTracked(event.id, tile.id, !pinned);
                                                    readBingos(true);
                                                }));
                                        }
                                    }
                                    card.add(gap(5));
                                    card.add(actionGrid(actions));
                                    if (linked && tile.id > 0 && open) {
                                        JLabel queued = left(small("", BINGO_GOLD));
                                        queued.setVisible(false);
                                        queuedRows.put(queued, tile.id);
                                        card.add(queued);
                                    }
                                    objectiveCards.put(tile, card);
                                    rows.add(card);
                                    rows.add(gap(5));
                                    if (linked && tile.metric != null && ("skill_xp".equals(tile.objective_type)
                                        || "boss_kc".equals(tile.objective_type))) {
                                        JLabel observed = left(small("", MUTED));
                                        observed.setBorder(createEmptyBorder(2, 8, 2, 8));
                                        observed.setToolTipText("Observed on this client this session. Official credit comes from Wise Old Man.");
                                        observed.setVisible(false);
                                        observedRows.put(observed, tile);
                                        card.add(observed);
                                    }
                                }
                                var empty = boardText("No matching objectives", SMALL, MUTED);
                                rows.add(empty);
                                Runnable applyFilters = () -> {
                                    objectiveSearch = search.getText();
                                    objectiveStatus = (String) statuses.getSelectedItem();
                                    objectiveType = (String) types.getSelectedItem();
                                    boolean any = false;
                                    for (var entry : objectiveCards.entrySet()) {
                                        boolean match = matchesObjective(entry.getKey(), objectiveSearch, objectiveStatus, objectiveType);
                                        entry.getValue().setVisible(match);
                                        any |= match;
                                    }
                                    empty.setVisible(!any);
                                    redraw(rows);
                                };
                                search.getDocument().addDocumentListener(new javax.swing.event.DocumentListener() {
                                    public void insertUpdate(javax.swing.event.DocumentEvent e) { applyFilters.run(); }
                                    public void removeUpdate(javax.swing.event.DocumentEvent e) { applyFilters.run(); }
                                    public void changedUpdate(javax.swing.event.DocumentEvent e) { applyFilters.run(); }
                                });
                                statuses.addActionListener(e -> applyFilters.run());
                                types.addActionListener(e -> applyFilters.run());
                                applyFilters.run();
                            }
                        }
                        rows.add(gap(10));
                        rows.add(fullWidthButton("Saved proofs", "Show local manual-only evidence files",
                            () -> showSavedProofs(event.id, token, character)));
                        rows.add(gap(4));
                        rows.add(fullWidthButton("Open event on website", "Open the full event, standings and administration on Soulrend",
                            () -> LinkBrowser.browse(BingoApiClient.site() + "/events/" + event.id + "/")));
                    }
                    if (list.registration_events != null && !list.registration_events.isEmpty()) {
                        rows.add(boardText("Upcoming registration", BOLD, WHITE));
                        for (var entry : list.registration_events) {
                            if (entry == null || entry.id <= 0 || entry.name == null) continue;
                            var card = bingoCard(BINGO_GOLD);
                            card.add(boardText(entry.name, BOLD, WHITE));
                            if (entry.start_at_epoch > 0) card.add(boardText(countdownText(entry.start_at_epoch,
                                System.currentTimeMillis() / 1000), SMALL, BINGO_TEXT));
                            if (entry.prize_pool_gp != null) card.add(boardText("Prize pool: "
                                + java.text.NumberFormat.getIntegerInstance().format(entry.prize_pool_gp) + " GP", SMALL, BINGO_GOLD));
                            card.add(boardText("Buy-in: " + (entry.buy_in_amount == null || entry.buy_in_amount.isBlank()
                                ? "Free entry" : entry.buy_in_amount), SMALL, BINGO_TEXT));
                            if ("available".equals(entry.status)) {
                                card.add(left(flatButton("Request registration", "Organizer approval required", BINGO_GOLD,
                                    () -> requestRegistration(entry, token, character))));
                            } else card.add(boardText("pending".equals(entry.status) ? "Awaiting organizer approval"
                                : "Registration " + entry.status, SMALL, BINGO_TEXT));
                            rows.add(card);
                        }
                    }
                }
                refreshObservedGains();
                setContent(rows, !manual && !failed && selected == resolvedEvent);
            });
        });
    }

    /** Card actions two to a row; a lone action fills the row. */
    static JPanel actionGrid(List<JButton> actions) {
        var grid = left(new JPanel(new GridLayout(0, actions.size() == 1 ? 1 : 2, 4, 4)));
        grid.setOpaque(false);
        for (var action : actions) {
            action.setBorder(createEmptyBorder(5, 4, 5, 4));
            grid.add(action);
        }
        return capH(grid);
    }

    private static boolean visibleBingoTile(BingoApiClient.BoardTile tile) {
        return tile.name != null && !"hidden".equals(tile.status) && !"locked".equals(tile.status);
    }

    static boolean visibleCombatAchievement(BingoApiClient.BoardTile tile) {
        return visibleBingoTile(tile) && "ca".equals(tile.objective_type);
    }

    static final String CA_REPEAT_GUIDANCE = "Already completed this Combat Achievement? "
        + "In OSRS, open Settings (wrench), search for Repeat completion and enable the "
        + "Combat Achievement notifications. Attempt the task again while Soulrend is connected.\n\n"
        + "The objective must allow repeats and the game must send a completion message. "
        + "Some tasks may send no repeat message. Only new attempts can count, and the website handles approval.";

    private JPanel combatAchievementReminder(boolean allowsRepeats) {
        var reminder = bingoCard(BINGO_GOLD);
        var info = flatButton("Combat Achievement info", "Open OSRS repeat-completion instructions", BINGO_GOLD,
            () -> showBingoDetails("Combat Achievements", CA_REPEAT_GUIDANCE));
        info.setIcon(new GlyphIcon(STAR, 12, BINGO_GOLD));
        reminder.add(left(info));
        var setting = boardText("Repeat notifications: Not verified", SMALL, BINGO_GOLD);
        setting.setVisible(!caReminderDismissed);
        reminder.add(setting);
        var dismiss = new JButton("Got it");
        styleFlatButton(dismiss, BINGO_TEXT);
        dismiss.addActionListener(e -> {
            caReminderDismissed = true;
            setting.setVisible(false);
            dismiss.setVisible(false);
            redraw(reminder);
        });
        dismiss.setVisible(!caReminderDismissed);
        reminder.add(left(dismiss));
        if (allowsRepeats) info.setToolTipText("A visible objective allows repeat completions. Open OSRS setup instructions.");
        return reminder;
    }

    private JComponent objectiveHeading(BingoApiClient.BoardTile tile) {
        var header = new JPanel(new BorderLayout(5, 0));
        header.setOpaque(false);
        var icon = new JLabel(new GlyphIcon(tile.credited ? CHECK : STAR, 15, BINGO_GOLD));
        icon.setPreferredSize(new Dimension(34, 34));
        icon.setHorizontalAlignment(SwingConstants.CENTER);
        icon.setVerticalAlignment(SwingConstants.CENTER);
        header.add(icon, WEST);
        if (tile.item_id > 0 && items != null) {
            var cached = objectiveItems.get(tile.item_id);
            if (cached != null) icon.setIcon(cached);
            else {
                var item = items.getImage(tile.item_id);
                item.onLoaded(() -> invokeLater(() -> {
                    var scaled = objectiveItems.computeIfAbsent(tile.item_id, id ->
                        new ImageIcon(item.getScaledInstance(24, -1, Image.SCALE_SMOOTH)));
                    icon.setIcon(scaled);
                }));
            }
        } else if ("skill_xp".equals(tile.objective_type) && tile.metric != null && skills != null) {
            try {
                var skill = net.runelite.api.Skill.valueOf(tile.metric.toUpperCase(Locale.ROOT));
                icon.setIcon(new ImageIcon(skills.getSkillImage(skill, true)));
            } catch (IllegalArgumentException ignored) {
                // Unknown metrics retain the default icon.
            }
        } else if (BingoApiClient.isBingoIconPath(tile.icon_path)) {
            if (api != null) api.objectiveIcon(tile.icon_path, loaded -> {
                if (loaded != null) {
                    if (SwingUtilities.isEventDispatchThread()) icon.setIcon(loaded);
                    else invokeLater(() -> icon.setIcon(loaded));
                }
            });
        }
        var title = new ClipLabel(wrapHtml(esc(fontSafe(tile.name)), STATUS_WRAP_PX - 51));
        title.setFont(BOLD);
        title.setForeground(WHITE);
        title.setVerticalAlignment(SwingConstants.CENTER);
        title.setToolTipText(wrapHtml(esc(tile.name), STATUS_WRAP_PX));
        header.add(title, CENTER);
        return left(capH(header));
    }

    private void requestRegistration(BingoApiClient.EventSummary event, String token, String character) {
        if (!canRequestClassicRegistration(token, character)
                || !ClassicRegistration.confirm(this, event.name, event.buy_in_amount, event.allow_outside_clan)
                || !canRequestClassicRegistration(token, character)) return;
        planningWriteInFlight = true;
        ClassicRegistration.dispatch(interactive(), () -> api.registrationRequest(event.id, token, character), outcome -> {
            planningWriteInFlight = false;
            if (!onScreen || !api.trackerIdentityMatches(token, character)) return;
            showBingoDetails("Registration", ClassicRegistration.feedback(outcome));
            nextRead = 0;
            if (reading) liveReadPending = true;
            else readBingos(true);
        });
    }

    private boolean canRequestClassicRegistration(String token, String character) {
        return onScreen && companionSession == null && !planningWriteInFlight && !reading
            && api.trackerIdentityMatches(token, character);
    }

    private void showSavedProofs(int event, String token, String character) {
        interactive().execute(() -> {
            var proofs = data.savedProofPaths(event, token, character);
            invokeLater(() -> {
                if (!Objects.equals(token, api.playerToken) || !Objects.equals(character, data.myRsn())
                        || selectedEvent != event || api.isAccountPaused() || !onScreen) return;
                showBingoDetails("Saved proofs", proofs.isEmpty()
                    ? "No local manual-only evidence. Enable Save uncertain evidence locally to keep ambiguous drop screenshots."
                    : "These files are never automatically uploaded. Copy the file path into the website's manual proof upload. Files expire after seven days.\n\n"
                        + String.join("\n\n", proofs));
            });
        });
    }

    private void addPlanningNote(int event, String token, String character, long revision, int tile) {
        var input = new JTextArea(5, 23);
        input.setLineWrap(true);
        input.setWrapStyleWord(true);
        if (showConfirmDialog(this, new JScrollPane(input), "Add private team note", OK_CANCEL_OPTION)
                != OK_OPTION) return;
        String note = input.getText().strip();
        if (note.isEmpty() || note.length() > 2000) {
            showBingoDetails("Team plan", "Write a note of 1–2,000 characters.");
            return;
        }
        writePlan(event, token, character, Map.of("revision", revision, "tile_id", tile,
            "action", "note_add", "body", note));
    }

    private void writePlan(int event, String token, String character, Map<String, Object> action) {
        if (planningWriteInFlight || reading || selectedEvent != event || !Objects.equals(token, api.playerToken)
                || !Objects.equals(character, data.myRsn()) || api.isAccountPaused()) return;
        planningWriteInFlight = true;
        interactive().execute(() -> {
            int result = api.planningAction(event, token, character, action);
            invokeLater(() -> {
                planningWriteInFlight = false;
                if (!Objects.equals(token, api.playerToken) || !Objects.equals(character, data.myRsn())
                        || selectedEvent != event || api.isAccountPaused() || !onScreen) return;
                if (result != 200) {
                    showBingoDetails("Team plan", result == 409 ? "The plan changed. Review the refreshed plan before trying again."
                        : "The change could not be confirmed. Review the current plan before retrying.");
                }
                nextRead = 0;
                if (reading) liveReadPending = true;
                else readBingos(true);
            });
        });
    }

    private void showObjectiveDetails(BingoApiClient.BoardTile tile, String status, String scope) {
        String text = status + " · " + scope;
        if (tile.target != null) text += "\n" + tile.value + " / " + tile.target + BingoApiClient.unitSuffix(tile.unit);
        if (tile.live_estimate != null) text += "\nRuneLite estimate: " + String.format(Locale.ROOT, "%,d", tile.live_estimate)
            + BingoApiClient.unitSuffix(tile.unit) + " (awaiting WOM verification)";
        if (tile.projected_amount != null && tile.value_amount != null && tile.projected_amount > tile.value_amount)
            text += "\nIncluding pending · " + String.format(Locale.ROOT, "%,d", tile.projected_amount) + BingoApiClient.unitSuffix(tile.unit);
        if (tile.timing != null) {
            var timing = tile.timing;
            text += "\n\n" + (timing.mission ? "Mission · " : "") + timing.points + " points";
            if (timing.first_bonus > 0) text += "\nFirst confirmed team: +" + timing.first_bonus + " bonus points";
            if (timing.expires_at != null) {
                try { text += "\nDeadline: " + java.time.OffsetDateTime.parse(timing.expires_at).atZoneSameInstant(java.time.ZoneId.systemDefault()).format(java.time.format.DateTimeFormatter.ofPattern("dd MMM yyyy HH:mm z")); }
                catch (java.time.DateTimeException ignored) { text += "\nDeadline unavailable"; }
            }
            if (timing.point_delta != 0 && timing.step_minutes != null) text += "\nPoint change: " + timing.point_delta + " every " + timing.step_minutes + " min";
        }
        String cap = contributionCapText(tile);
        if (cap != null) text += "\n" + cap;
        String collaboration = collaborationProgressText(tile);
        if (collaboration != null) text += "\n" + collaboration;
        if (hasPersonalProgress(tile)) text += "\n" + personalProgressText(tile);
        if (tile.tracking != null && tile.tracking.summary != null) {
            var tracking = tile.tracking;
            text += "\n\nHow it counts:\n" + tracking.summary;
            if (tracking.quantity != null) text += "\nRequired: " + tracking.quantity;
            if (tracking.source != null) text += "\nSource: " + tracking.source;
            if (tracking.activity != null) text += "\nActivity: " + tracking.activity;
            if (tracking.difficulty != null) text += "\nDifficulty: " + tracking.difficulty;
            if (tracking.max_duration_cs != null) text += "\nMaximum time: " + tracking.max_duration_cs / 100.0 + " seconds";
            if (tracking.min_raid_level != null) text += "\nMinimum raid level: " + tracking.min_raid_level;
            if (Boolean.TRUE.equals(tracking.own_deathless)) text += "\nDeathless required";
        }
        if (tile.description != null && !tile.description.isBlank()) text += "\n\n" + tile.description;
        if (tile.notes != null && !tile.notes.isBlank()) text += "\n\nNotes: " + tile.notes;
        if (tile.assignments != null && !tile.assignments.isEmpty()) {
            text += "\n\nTeam assignments:";
            for (var assignment : tile.assignments) text += "\n" + assignment.name + " · " + assignment.intention;
        }
        if (tile.team_notes != null && !tile.team_notes.isEmpty()) {
            text += "\n\nPrivate team notes:";
            for (var note : tile.team_notes) text += "\n" + note.author + ": " + note.body;
        }
        if (tile.npc_requirements != null && !tile.npc_requirements.isEmpty()) {
            text += "\n\n" + ("sets".equals(tile.npc_strategy) ? "All NPCs required"
                : "any".equals(tile.npc_strategy) ? "Any one NPC requirement" : "Shared kill target");
            if ("solo".equals(tile.scope)) text += " · Solo best";
            for (var requirement : tile.npc_requirements) {
                if (requirement == null || requirement.name == null || requirement.value < 0) continue;
                text += "\n" + Ui.plainText(requirement.name) + " · " + String.format(Locale.ROOT, "%,d", requirement.value)
                    + (requirement.target == null ? "" : " / " + String.format(Locale.ROOT, "%,d", requirement.target)) + " kills";
            }
        }
        if (tile.composition != null) for (var stage : tile.composition) {
            if (stage == null || stage.parts == null) continue;
            text += "\n\n" + (tile.composition_personal ? "Your stage " : "Stage ") + stage.number + " · " + stage.needed + " of " + stage.parts.size() + (stage.locked ? " · Locked" : "");
            for (var part : stage.parts) {
                if (part == null || part.label == null) continue;
                text += "\n" + part.label + " · " + part.approved + "/" + part.quantity
                    + (part.projected > part.approved ? " (" + part.projected + " incl. pending)" : "");
            }
        }
        if (visibleCombatAchievement(tile)) {
            text += tile.allow_repeat ? "\n\nThis objective allows repeat completions."
                : "\n\nThis objective requires a first-time completion.";
        }
        showBingoDetails(tile.name, text);
    }

    private void showBingoDetails(String title, String text) {
        var details = new JTextArea(text, 7, 25);
        details.setEditable(false);
        details.setLineWrap(true);
        details.setWrapStyleWord(true);
        details.setCaretPosition(0);
        showMessageDialog(this, new JScrollPane(details), title, INFORMATION_MESSAGE);
    }

    private static final Color BINGO_PURPLE = new Color(0xa981ed);
    private static final Color BINGO_GOLD = new Color(0xd9ae65);
    private static final Color BINGO_GREEN = new Color(0xa0e7bc);
    private static final Color BINGO_RED = new Color(0xf09192);
    private static final Color BINGO_TEXT = new Color(0xd7caeb);

    static JPanel bingoCard(Color accent) {
        // Rows and session-progress labels are added after construction. Measure the card
        // when its parent lays it out, so a once-empty card cannot clip its own contents.
        var card = new JPanel() {
            @Override
            public Dimension getMaximumSize() {
                return new Dimension(Integer.MAX_VALUE, getPreferredSize().height);
            }
        };
        card.setLayout(new BoxLayout(card, BoxLayout.Y_AXIS));
        card.setOpaque(true);
        card.setBackground(new Color(0x20172c));
        card.setBorder(createCompoundBorder(createMatteBorder(1, 3, 1, 1, accent),
            createEmptyBorder(7, 8, 7, 8)));
        return left(card);
    }

    static String bingoStatus(BingoApiClient.BoardTile tile) {
        return "expired".equals(tile.status) ? "Expired" : "pending".equals(tile.status) ? "Pending approval" : tile.credited ? "Completed"
            : "rejected".equals(tile.status) ? "Rejected"
            : (tile.value_amount != null && tile.value_amount > 0 || tile.npc_requirements != null && tile.npc_requirements.stream().anyMatch(row -> row != null && row.value > 0)) ? "In progress" : "Available";
    }

    static void addBingoProgress(JPanel card, BingoApiClient.BoardTile tile, String status, String scope, Color accent) {
        card.add(boardText(status, SMALL, accent));
        if (tile.timing != null) card.add(boardText((tile.timing.mission ? "Mission · " : "") + tile.timing.points + (tile.timing.points == 1 ? " pt" : " pts") + (tile.timing.first_bonus > 0 ? " · +" + tile.timing.first_bonus + " first" : ""), SMALL, BINGO_GOLD));
        card.add(boardText(tile.target == null ? scope
            : ("solo".equals(tile.scope) ? "Solo best" : scope) + " · " + tile.value + " / " + tile.target + BingoApiClient.unitSuffix(tile.unit), SMALL, BINGO_TEXT));
        if (tile.live_estimate != null) card.add(boardText("Est. " + String.format(Locale.ROOT, "%,d", tile.live_estimate) + " · WOM pending", SMALL, BINGO_GOLD));
        if (tile.target != null && tile.value_amount != null && tile.target_amount != null) {
            card.add(bingoMeter(tile.value_amount, tile.target_amount, accent));
        }
        if (tile.projected_amount != null && tile.value_amount != null && tile.projected_amount > tile.value_amount) {
            card.add(boardText("Including pending · " + String.format(Locale.ROOT, "%,d", tile.projected_amount)
                + BingoApiClient.unitSuffix(tile.unit), SMALL, BINGO_GOLD));
        }
        String cap = contributionCapText(tile);
        if (cap != null) card.add(boardText(cap, SMALL, BINGO_TEXT));
        String collaboration = collaborationProgressText(tile);
        if (collaboration != null) {
            var teammates = boardText(collaboration, SMALL, BINGO_TEXT);
            teammates.setToolTipText("Both the team target and minimum number of teammates must be confirmed by the website.");
            card.add(teammates);
        }
        if (hasPersonalProgress(tile)) {
            var personal = boardText(personalProgressText(tile), SMALL, BINGO_TEXT);
            personal.setToolTipText("Your credited website-player progress in this event, across eligible characters. Individual item-pool totals need not add up to team progress.");
            card.add(personal);
        }
    }

    static String contributionCapText(BingoApiClient.BoardTile tile) {
        var rule = tile.collaboration;
        return "team".equals(tile.scope) && visibleBingoTile(tile) && rule != null
            && rule.maximum_each != null && rule.maximum_each > 0
            ? "Cap · " + String.format(Locale.ROOT, "%,d", rule.maximum_each) + BingoApiClient.unitSuffix(tile.unit) + " / player" : null;
    }

    static String collaborationProgressText(BingoApiClient.BoardTile tile) {
        var rule = tile.collaboration;
        if (!"team".equals(tile.scope) || "hidden".equals(tile.status) || "locked".equals(tile.status)
                || rule == null || rule.minimum_players == null || rule.qualifying_players == null
                || rule.minimum_players < 2 || rule.minimum_players > 100
                || rule.qualifying_players < 0) return null;
        if ("useful_items".equals(rule.mode)) {
            return String.format(Locale.ROOT, "%d / %d teammates · item each",
                rule.qualifying_players, rule.minimum_players);
        }
        if (rule.minimum_each == null || rule.minimum_each < 1) return null;
        return String.format(Locale.ROOT, "%d / %d teammates · %,d each",
            rule.qualifying_players, rule.minimum_players, rule.minimum_each)
            + BingoApiClient.unitSuffix(tile.unit);
    }

    static boolean hasPersonalProgress(BingoApiClient.BoardTile tile) {
        return !"hidden".equals(tile.status) && !"locked".equals(tile.status)
            && (tile.personal_useful_items != null && tile.personal_useful_items >= 0
                || tile.personal_amount != null && tile.personal_amount >= 0);
    }

    static String personalProgressText(BingoApiClient.BoardTile tile) {
        if (tile.personal_useful_items != null && tile.personal_useful_items >= 0) {
            return "You · " + String.format(Locale.ROOT, "%,d", tile.personal_useful_items)
                + (tile.personal_useful_items == 1 ? " item" : " items");
        }
        return "You · " + String.format(Locale.ROOT, "%,d", tile.personal_amount)
            + BingoApiClient.unitSuffix(tile.unit);
    }

    private static JProgressBar bingoMeter(long value, long target, Color accent) {
        var meter = new JProgressBar(0, 100);
        meter.setValue(target > 0 ? (int) Math.min(100, Math.max(0, 100.0 * value / target)) : 0);
        meter.setForeground(accent);
        meter.setBackground(new Color(0x392a4a));
        meter.setBorderPainted(false);
        meter.setPreferredSize(new Dimension(0, 5));
        meter.getAccessibleContext().setAccessibleName(value + " of " + target);
        return left(capH(meter));
    }

    private void refreshObservedGains() {
        if (tab != CLAN) return;
        updateEventCountdown();
        String token = api.playerToken;
        String character = data.myRsn();
        var gains = Objects.equals(token, panelToken) && Objects.equals(character, panelCharacter) && !api.isAccountPaused()
            ? data.sessionGains(character, token) : Map.<String, Long>of();
        if (sessionStatsLabel != null) {
            sessionStatsLabel.setText(SessionGains.summary(gains));
            sessionStatsLabel.setVisible(!gains.isEmpty());
        }
        queuedRows.forEach((label, tile) -> {
            long count = Objects.equals(token, panelToken) && Objects.equals(character, panelCharacter) && !api.isAccountPaused()
                ? data.queuedEvidenceCount(selectedEvent, tile) : 0;
            label.setText("Local evidence queued · " + count);
            label.setVisible(count > 0);
        });
        observedRows.forEach((label, tile) -> {
            long gain = gains.getOrDefault(tile.objective_type + ":" + tile.metric, 0L);
            String text = gain > 0 ? "Observed: +" + gain + ("skill_xp".equals(tile.objective_type) ? " XP" : " KC") + " this session" : "";
            if (!Objects.equals(text, label.getText())) label.setText(text);
            if (label.isVisible() != (gain > 0)) label.setVisible(gain > 0);
        });
    }

    private static JLabel boardText(String text) {
        return boardText(text, SMALL, MUTED);
    }

    static JLabel boardText(String text, Font font, Color color) {
        var label = new ClipLabel(wrapHtml(esc(fontSafe(text)), STATUS_WRAP_PX));
        label.setFont(font);
        label.setForeground(color);
        return left(label);
    }

    static int healthyReadInterval(boolean live) {
        return live ? LIVE_READ_INTERVAL_MS : POLL_INTERVAL_MS;
    }

    /** EDT-only: coalesce independent push/receipt invalidations, without waiting
     * for the evidence worker. No server data is accepted from the notification. */
    void queueScopedBingoRefresh(String token, String character) {
        if (!matchesRefreshScope(token, character)) return;
        refreshToken = token;
        refreshCharacter = character;
        if (!scopedRefreshTimer.isRunning()) scopedRefreshTimer.start();
    }

    private boolean matchesRefreshScope(String token, String character) {
        return onScreen && token != null && !token.isBlank()
            && character != null && !character.isBlank()
            && Objects.equals(token, api.playerToken)
            && Rsn.same(character, data.myRsn()) && !api.isAccountPaused();
    }

    void runScopedRefresh() {
        String token = refreshToken, character = refreshCharacter;
        cancelScopedRefresh();
        if (!matchesRefreshScope(token, character)) return;
        // An authenticated receipt/push invalidates the authorized catalog, not just
        // the legacy board. Local pin changes still use the ordinary polling path.
        if (companionSession != null) companionSession.liveInvalidated();
        else liveBingoRefresh();
    }

    private void cancelScopedRefresh() {
        scopedRefreshTimer.stop();
        refreshToken = null;
        refreshCharacter = null;
    }

    void liveBingoRefresh() {
        if (!onScreen) return;
        if (companionSession != null) { refresh(false); return; }
        if (reading) {
            liveReadPending = true;
            return;
        }
        nextRead = 0;
        readBingos(false);
    }

    boolean companionPreviewEnabled() {
        if (!SoulrendBuild.STAGING_ONLY || configManager == null) return false;
        String stored = configManager.getConfiguration(SoulrendBuild.CONFIG_GROUP, "companionPreview");
        return stored == null || "true".equals(stored);
    }

    void companionPreferencesChanged() {
        if (!onScreen || companionSession == null || companionPreferencesPending) return;
        companionPreferencesPending = true;
        invokeLater(() -> {
            companionPreferencesPending = false;
            if (onScreen && companionSession != null) {
                closeCompanion();
                refresh(true);
            }
        });
    }

    private boolean canMountCompanion(String token, String character) {
        return companionPreviewEnabled() && BingoApiClient.STAGING_SITE.equals(BingoApiClient.site())
            && api.trackerIdentityMatches(token, character);
    }

    /** Mount in RuneLite's existing wrapper, not inside a second nested scrolling sidebar. */
    private void mountCompanion(String token, String character) {
        closeCompanion();
        generation++;
        reading = false;
        liveReadPending = false;
        cancelScopedRefresh();
        nextRead = 0;
        lastBingoRenderKey = null;
        companionSession = new CompanionSidebarSession(this, token, character);
        getWrappedPanel().removeAll();
        getWrappedPanel().add(companionSession.component(), CENTER);
        getWrappedPanel().revalidate(); getWrappedPanel().repaint();
    }

    private void closeCompanion() {
        if (companionSession == null) return;
        CompanionSidebarSession old = companionSession;
        companionSession = null;
        old.close();
        getWrappedPanel().removeAll();
        getWrappedPanel().add(getScrollPane(), CENTER);
        getWrappedPanel().revalidate(); getWrappedPanel().repaint();
        if (onScreen) budgetPilotTimer.start();
    }

    void fallbackToLegacy(CompanionSidebarSession source, String token, String character) {
        if (companionSession != source || !onScreen || !canMountCompanion(token, character)) return;
        fallbackToken = token;
        fallbackCharacter = character;
        openLegacyFromCompanion(0, false);
        companionBack.setText("Retry companion");
    }

    private void clearCompatibilityFallback() {
        fallbackToken = null;
        fallbackCharacter = null;
        companionBack.setText("Back to events");
    }

    /** Transitional access to existing authoritative Classic controls and account inbox. */
    void openLegacyFromCompanion(int eventId, boolean inbox) {
        if (companionSession == null || !onScreen) return;
        legacyChoice = true;
        closeCompanion();
        pendingCompanionClassicId = eventId;
        nextRead = 0;
        companionBack.setVisible(companionPreviewEnabled());
        selectTab(inbox ? NOTIFICATIONS : CLAN);
        refresh(true);
    }

	void refresh(boolean manual) {
        if (!onScreen) return;
        String token = api.playerToken, character = data.myRsn();
        if (companionSession != null && (!canMountCompanion(token, character) || !companionSession.matches(token, character))) {
            closeCompanion();
            legacyChoice = false;
        }
        boolean available = canMountCompanion(token, character);
        if (fallbackToken != null && (!available || !Objects.equals(fallbackToken, token)
                || !Objects.equals(fallbackCharacter, character))) {
            clearCompatibilityFallback();
            legacyChoice = false;
        }
        companionBack.setVisible(available && legacyChoice);
        if (!available) legacyChoice = false;
        if (available && !legacyChoice) {
            if (companionSession == null) mountCompanion(token, character);
            companionSession.refresh(manual);
        } else {
            readBingos(manual);
        }
	}

	void refreshing(boolean on) {
		refreshButton.setEnabled(!on);
		refreshButton.setText(on ? "Refreshing…" : "Refresh");
	}

	void tileCompleted() { liveBingoRefresh(); }

	void boardChanged() { invokeLater(this::liveBingoRefresh); }

	void liveCountsMoved() { invokeLater(this::refreshObservedGains); }


	// ---- Render states ----------------------------------------------------------------------------

	void renderLoading() {
		// The picker STAYS. Switching clan renders this state on purpose, and yanking the control the
		// member is holding — then putting it back a second later — reads as the click having failed.
		var loading = new ClipLabel("Loading progress…", SwingConstants.CENTER);
		loading.setForeground(MUTED);
		loading.setBorder(createEmptyBorder(24, 0, 0, 0));
		setContent(loading);
	}


	/** Connection card for a new installation. */
	JPanel firstRunCard() {
		// A column that opens with a small gold section label (the panel's header style) and the gap under it.
		var card = column();
		addAll(card, small("New here?", BRAND_ORANGE), gap(6));
		card.setBorder(createEmptyBorder(8, 0, 0, 0));
		card.add(note("Connect your Soulrend account to see your events, progress and notifications in RuneLite."));
		var site = styleLink(new ClipLabel(BingoApiClient.site().replaceFirst("^https?://", "")), "Open Soulrend in your browser",
			() -> LinkBrowser.browse(BingoApiClient.site()));
		site.setIcon(new GlyphIcon(EXTERNAL, 11));
		site.setHorizontalTextPosition(SwingConstants.LEADING);
		site.setBorder(createEmptyBorder(6, 0, 0, 0));
		card.add(site);

		return card;
	}

	/** A wrapped grey paragraph at the panel's width — long copy clips rather than wraps without it. */
	static JLabel note(String text) {
		var label = new ClipLabel(wrapHtml(esc(text), STATUS_WRAP_PX));
		label.setFont(SMALL);
		label.setForeground(MUTED);
		return label;
	}

	/** Muted small text that wraps at {@code widthPt} rather than clipping. */
	static JLabel note(String text, int widthPt) {
		var l = new JLabel(wrapHtml(esc(text), widthPt));
		l.setFont(SMALL);
		l.setForeground(MUTED);
		return left(l);
	}

	/** A card's white bold title and the gap under it. */
	static JPanel cardTitle(String text) {
		var p = column();
		addAll(p, left(bold(text)), gap(6));
		return capH(p);
	}

	/** Small white bold text. */
	static JLabel bold(String text) {
		return label(text, SMALL.deriveFont(Font.BOLD), WHITE);
	}

	/**
	 * Banner clips, which are files in a folder on THIS machine.
	 *
	 * <p>Nothing here is per account or per clan — swapping character or clan doesn't change which
	 * .wav files are on your disk — so the list is the same wherever you are in the panel. A lit
	 * swatch is in the play cycle, a hollow one is muted, and clicking the row flips it.
	 */
	JPanel buildBingoSoundControls() {
		var panel = column();
		// Read the same typed configuration as BannerSoundService and RuneLite's settings.
		SoulrendConfig settings = configManager == null ? new SoulrendConfig() {}
			: configManager.getConfig(SoulrendConfig.class);
		var volume = new JSlider(0, 100, Math.max(0, Math.min(100, settings.bannerSoundVolume())));
		volume.setOpaque(false);
		volume.getAccessibleContext().setAccessibleName("Bingo notification volume");
		var volumeLabel = small("Volume " + volume.getValue() + "%", WHITE);
		volumeLabel.setLabelFor(volume);
		volume.addChangeListener(event -> {
			int value = volume.getValue();
			volumeLabel.setText("Volume " + value + "%");
			if (!volume.getValueIsAdjusting() && configManager != null) {
				configManager.setConfiguration(SoulrendBuild.CONFIG_GROUP, "bannerSoundVolume", value);
			}
		});
		panel.add(volumeLabel);
		panel.add(capH(volume));
		panel.add(note("Mute individual cues in RuneLite's Soulrend plugin settings.", 158));
		panel.add(gap(5));
		panel.add(fullWidth(flatButton("Preview: My progress", "Play Retro Game Notification at my configured volume",
			WHITE, () -> data.previewBingoCue(BannerSoundService.BingoCue.SELF_PROGRESS))));
		panel.add(gap(3));
		panel.add(fullWidth(flatButton("Preview: Teammate progress", "Play Happy Bell at my configured volume",
			WHITE, () -> data.previewBingoCue(BannerSoundService.BingoCue.TEAM_PROGRESS))));
		panel.add(gap(3));
		panel.add(fullWidth(flatButton("Preview: BINGOOOOO!", "Play Small Win at my configured volume",
			WHITE, () -> data.previewBingoCue(BannerSoundService.BingoCue.COMPLETION))));
		panel.add(gap(3));
		panel.add(fullWidth(flatButton("Preview: Team bingo complete", "Play the team victory sound at my configured volume",
			WHITE, () -> data.previewBingoCue(BannerSoundService.BingoCue.TEAM_BINGO_COMPLETE))));
		return capH(panel);
	}


	// ---- Component builders -----------------------------------------------------------------------


	// ---- Tiles and Teams pages --------------------------------------------------------------------

	/** Install one row listener on the panel and every label nested inside it. */
	static void addMouseListenerToTree(Component component, MouseAdapter listener) {
		component.addMouseListener(listener);
		if (component instanceof Container) for (var child : ((Container) component).getComponents()) addMouseListenerToTree(child, listener);
	}

	static void addAll(Container into, Component... parts) {
		for (var c : parts) into.add(c);
	}

	static void redraw(JComponent c) {
		c.revalidate();
		c.repaint();
	}

	/** Swap the single content component and repaint. */
	void setContent(Component component) {
		setContent(component, false);
	}

	void setContent(Component component, boolean preserveScroll) {
		invokeLater(() -> {
			if (content.getComponentCount() == 1 && content.getComponent(0) == component) return;
			JScrollPane scroll = preserveScroll
				? (JScrollPane) SwingUtilities.getAncestorOfClass(JScrollPane.class, content) : null;
			Point previous = scroll == null ? null : scroll.getViewport().getViewPosition();
			content.removeAll();
			if (component instanceof JComponent) ((JComponent) component).setAlignmentX(LEFT_ALIGNMENT);
			content.add(component);
			redraw(content);
			if (scroll != null) invokeLater(() -> {
				if (content.getComponentCount() != 1 || content.getComponent(0) != component) return;
				restoreBingoScroll(scroll.getViewport(), previous);
			});
		});
	}

	static void restoreBingoScroll(JViewport viewport, Point previous) {
		Dimension extent = viewport.getExtentSize();
		Dimension view = viewport.getViewSize();
		viewport.setViewPosition(new Point(
			Math.max(0, Math.min(previous.x, view.width - extent.width)),
			Math.max(0, Math.min(previous.y, view.height - extent.height))));
	}

	// ---- Soulrend-themed widget chrome ---------------------------------------------------------------

	/** A themed action button, wired to one thing it does. */

	static JButton flatButton(String label, String tooltip, Color foreground, Runnable onClick) {
		var b = new JButton(label);
		styleFlatButton(b, foreground);
		b.setToolTipText(tooltip);
		b.addActionListener(e -> onClick.run());
		return b;
	}


	/** An orange {@link #flatButton} holding a whole row, so a lone action doesn't sit in half a line. */
	static JPanel fullWidthButton(String label, String tooltip, Runnable onClick) {
		return fullWidth(flatButton(label, tooltip, BRAND_ORANGE, onClick));
	}

	static JPanel fullWidth(JButton button) {
		return buttons(new GridLayout(1, 1), button);
	}

	/**
	 * Buttons in a grid row. The height cap matters: a grid inside a vertical BoxLayout will happily
	 * stretch to whatever space is left, which turns a pair of buttons into a pair of slabs.
	 */
	static JPanel buttons(GridLayout layout, JButton... buttons) {
		var row = left(new JPanel(layout));
		row.setBackground(DARK_GRAY_COLOR);
		for (var b : buttons) row.add(b);
		return capH(row);
	}

	static void styleFlatButton(JButton b, Color foreground) {
		b.setFocusPainted(false);
		b.setForeground(foreground);
		b.setBackground(BUTTON_BG);
		b.setFont(SMALL);
		b.setBorder(createEmptyBorder(5, 10, 5, 10));
		// A raised row, like the site's: a rounded fill and no outline, painted once for every button.
		b.setContentAreaFilled(false);
		b.setOpaque(false);
		b.setUI(new BasicButtonUI() {
			public void paint(Graphics g, JComponent c) {
				var g2 = smooth(g);
				g2.setColor(c.getBackground());
				g2.fillRoundRect(0, 0, c.getWidth(), c.getHeight(), 8, 8);
				g2.dispose();
				super.paint(g, c);
			}
		});
		b.setCursor(Cursor.getPredefinedCursor(Cursor.HAND_CURSOR));
		b.addMouseListener(new MouseAdapter() {
			public void mouseEntered(MouseEvent e) {
				if (b.isEnabled()) b.setBackground(WIDGET_BORDER); // the hover: a step lighter
			}

			public void mouseExited(MouseEvent e) {
				b.setBackground(BUTTON_BG);
			}
		});
	}

	/** Flat combo for the clan selector and tile-status filter: dark field, gold arrow — default Swing sticks out. */
	static void styleCombo(JComboBox<?> combo) {
		combo.setBackground(WIDGET_BG);
		combo.setForeground(WHITE);
		combo.setFont(SMALL);
		combo.setBorder(createLineBorder(WIDGET_BORDER));
		combo.setUI(new BasicComboBoxUI() {
			protected JButton createArrowButton() {
				var arrow = new BasicArrowButton(
					SwingConstants.SOUTH, WIDGET_BG, WIDGET_BG, BRAND_ORANGE, WIDGET_BG);
				arrow.setBorder(createEmptyBorder());
				return arrow;
			}
		});
	}

}
