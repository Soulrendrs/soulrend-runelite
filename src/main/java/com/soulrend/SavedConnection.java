package com.soulrend;

import java.io.IOException;
import net.runelite.client.util.Filepath;

/**
 * The connection to Soulrend of this computer, for every RuneLite profile.
 *
 * <p>RuneLite keeps plugin settings per profile and can pick another profile for another character. A
 * profile without a connection of its own takes this one, so nobody has to connect once per profile.
 * A profile that has its own keeps it. Stays on this computer: unlike a profile it is never synced.
 */
final class SavedConnection {
	private Filepath directory;
	private volatile String started, ended;

	synchronized void setDirectory(Filepath directory) { this.directory = directory; }

	/** The player just connected: this connection replaces the saved one at the next {@link #sync}. */
	void started(String token) { started = token; }

	/** Signed out, or the website ended it: no profile may take this connection again. */
	void ended(String token) { ended = token; }

	/** Bring the file in line with this profile's token. Returns the token to use, null for none. Reads the disk. */
	synchronized String sync(String current) {
		boolean connected = current != null && !current.isBlank();
		if (directory == null) return connected ? current : null;
		var file = directory.joinSegment("token");
		String saved = DiskFiles.readText(file);
		if (saved != null) saved = saved.trim();
		if (saved != null && (saved.isEmpty() || saved.equals(ended))) {
			DiskFiles.deleteQuietly(file);
			saved = null;
		}
		if (!connected) return saved;
		if (!current.equals(saved) && !current.equals(ended) && (saved == null || current.equals(started)) && DiskFiles.ensureDir(directory) != null) {
			try {
				DiskFiles.writeAtomic(file, current);
			} catch (IOException | RuntimeException e) {
				// This profile still has its own copy; only the others will have to connect.
			}
		}
		return current;
	}
}
