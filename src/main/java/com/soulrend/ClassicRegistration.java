package com.soulrend;

import com.soulrend.overhaul.EventActions.Outcome;
import java.awt.Component;
import java.util.concurrent.Executor;
import java.util.concurrent.RejectedExecutionException;
import java.util.function.Consumer;
import java.util.function.IntSupplier;
import javax.swing.JOptionPane;
import javax.swing.JTextArea;
import javax.swing.SwingUtilities;

/** Shared consent and transport feedback for the existing Classic registration endpoint. */
final class ClassicRegistration {
    private ClassicRegistration() { }

    static boolean confirm(Component parent, String name, String buyIn, boolean outsideClan) {
        JTextArea message = new JTextArea("Request a place in " + name + "?\n"
            + (outsideClan ? "Outside-clan players may be considered." : "Soulrend clan members only.")
            + "\nBuy-in: " + (buyIn == null || buyIn.isBlank() ? "Free entry" : buyIn)
            + "\nAn organizer must approve and assign you. This does not pay your buy-in.");
        message.setEditable(false);
        message.setLineWrap(true);
        message.setWrapStyleWord(true);
        message.setColumns(24);
        return JOptionPane.showConfirmDialog(parent, message, "Request bingo registration",
            JOptionPane.OK_CANCEL_OPTION) == JOptionPane.OK_OPTION;
    }

    static void dispatch(Executor executor, IntSupplier request, Consumer<Outcome> callback) {
        try {
            executor.execute(() -> {
                Outcome result = outcome(request.getAsInt());
                SwingUtilities.invokeLater(() -> callback.accept(result));
            });
        } catch (RejectedExecutionException unavailable) {
            SwingUtilities.invokeLater(() -> callback.accept(Outcome.OFFLINE));
        }
    }

    static Outcome outcome(int status) {
        switch (status) {
            case 200: return Outcome.SUCCESS;
            case 401:
            case 403: return Outcome.UNAUTHORIZED;
            case 429: return Outcome.RATE_LIMITED;
            case 0: return Outcome.OFFLINE;
            default: return Outcome.UNAVAILABLE;
        }
    }

    static String feedback(Outcome outcome) {
        switch (outcome) {
            case SUCCESS: return "Request received. Await organizer approval.";
            case UNAUTHORIZED: return "Registration not authorized. Check your account and refresh.";
            case PAUSED: return "Character paused. Check your account and refresh.";
            case RATE_LIMITED: return "Registration temporarily limited. Wait and refresh before retrying.";
            case UNSUPPORTED: return "Registration not supported by this server or plugin version.";
            default: return "Registration not confirmed. Refresh before retrying.";
        }
    }
}
