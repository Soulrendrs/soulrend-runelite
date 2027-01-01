package com.soulrend;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertNull;

import java.nio.file.Path;
import net.runelite.client.util.Filepath;
import org.junit.Before;
import org.junit.Rule;
import org.junit.Test;
import org.junit.rules.TemporaryFolder;

/** One connection per computer, whichever RuneLite profile is active. */
public class SavedConnectionTest {
	@Rule public TemporaryFolder folder = new TemporaryFolder();
	private Filepath root;

	@Before
	public void root() throws Exception {
		var constructor = Filepath.class.getDeclaredConstructor(Path.class, Path.class);
		constructor.setAccessible(true);
		var path = folder.getRoot().toPath().toRealPath();
		root = constructor.newInstance(path, path);
	}

	/** A client that starts: nothing is remembered but the file. */
	private SavedConnection client() {
		var saved = new SavedConnection();
		saved.setDirectory(root.joinSegment("connection"));
		return saved;
	}

	@Test
	public void anotherProfileTakesTheConnectionThatIsAlreadyThere() {
		assertNull(client().sync(""));
		assertEquals("main", client().sync("main"));
		assertEquals("main", client().sync(null));
		assertEquals("main", client().sync(""));
	}

	@Test
	public void aProfileWithItsOwnConnectionKeepsItAndChangesNothing() {
		client().sync("main");
		assertEquals("iron", client().sync("iron"));
		assertEquals("main", client().sync(""));
	}

	@Test
	public void connectingAgainReplacesTheSavedOne() {
		client().sync("old");
		var client = client();
		client.started("new");
		assertEquals("new", client.sync("new"));
		assertEquals("new", client().sync(""));
	}

	@Test
	public void anEndedConnectionDoesNotComeBack() {
		client().sync("main");
		var client = client();
		client.ended("main");
		assertNull(client.sync(""));
		assertEquals("the profile still asks the website", "main", client.sync("main"));
		assertNull(client().sync(""));
	}

	@Test
	public void endingOneProfilesOwnConnectionLeavesTheSavedOne() {
		client().sync("main");
		var client = client();
		client.ended("iron");
		assertEquals("main", client.sync(""));
	}

	@Test
	public void withoutAPluginDirectoryNothingChanges() {
		assertEquals("main", new SavedConnection().sync("main"));
		assertNull(new SavedConnection().sync(""));
	}
}
