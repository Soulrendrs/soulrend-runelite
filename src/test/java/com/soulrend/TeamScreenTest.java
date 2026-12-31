package com.soulrend;

import com.google.gson.Gson;
import java.awt.Dimension;
import java.awt.image.BufferedImage;
import java.util.List;
import org.junit.Test;

import static org.junit.Assert.*;

/** The small board, the needed items and cheers as the website sends them. */
public class TeamScreenTest {
	static BingoApiClient.Screen screen(String json) { return new Gson().fromJson(json, BingoApiClient.Screen.class); }

	static final String START = "{\"board\":{\"rows\":2,\"columns\":2,\"cells\":["
		+ "{\"place\":0,\"id\":1,\"name\":\"Whip\",\"done\":true},"
		+ "{\"place\":1,\"id\":2,\"name\":\"Fangs\",\"done\":false,\"value\":4,\"target\":5},"
		+ "{\"place\":2,\"id\":3,\"name\":\"Visage\",\"done\":false}],\"lines\":[]},"
		+ "\"needed\":[{\"id\":4151,\"tile\":\"Whip\"}],\"can_cheer\":true,\"cheers\":[{\"id\":\"a\",\"from\":\"Dave\"}]}";
	static final String LINE = START.replace("\"Fangs\",\"done\":false", "\"Fangs\",\"done\":true").replace("\"lines\":[]", "\"lines\":[[0,1]]");

	@Test public void onlyWhatIsFinishedBeforeOurEyesLightsUp() {
		var team = new TeamScreen();
		team.update(7, "Bingo", screen(START), 1000);
		var board = team.board();
		assertEquals(0, board.cells[0].doneAt);
		assertNull("a hidden tile is an empty place", board.cells[3]);
		assertEquals("Fangs", board.closest().name);
		team.update(7, "Bingo", screen(LINE), 2000);
		board = team.board();
		assertEquals(0, board.cells[0].doneAt);
		assertEquals(2000, board.cells[1].doneAt);
		assertArrayEquals(new long[]{2000, 2000, 0, 0}, board.lineAt);
		team.update(7, "Bingo", screen(LINE), 3000);
		assertEquals(2000, team.board().cells[1].doneAt);
		assertArrayEquals(new long[]{2000, 2000, 0, 0}, team.board().lineAt);
	}

	@Test public void aFinishedBoardMakesWayForTheSecretTiles() {
		String secret = "{\"board\":{\"rows\":1,\"columns\":1,\"stage\":1,\"lines\":[],\"cells\":["
			+ "{\"place\":0,\"id\":9,\"name\":\"Pet\",\"done\":false}]}}";
		var team = new TeamScreen();
		team.update(7, "Bingo", screen(LINE), 1000);
		assertEquals("", BoardOverlay.stageLabel(team.board().stage));
		team.update(7, "Bingo", screen(secret), 2000);
		assertEquals(1, team.board().cells.length);
		assertTrue(BoardOverlay.stageLabel(team.board().stage).contains("Secret tile"));
		team.update(7, "Bingo", screen(secret.replace("false", "true")), 3000);
		assertEquals(3000, team.board().cells[0].doneAt);
		team.update(7, "Bingo", screen(LINE), 4000);
		assertEquals("a refused proof brings the board back without a flash", 0, team.board().cells[0].doneAt);
		assertArrayEquals(new long[4], team.board().lineAt);
	}

	@Test public void aTileWithoutAPictureShowsTheBingoPicture() {
		var team = new TeamScreen();
		team.update(7, "Bingo", screen(START), 1000);
		int cell = 40;
		var image = new java.awt.image.BufferedImage(100, 100, java.awt.image.BufferedImage.TYPE_INT_ARGB);
		var g = image.createGraphics();
		BoardOverlay.paint(g, team.board(), cell, 1000, false);
		g.dispose();
		var colours = new java.util.HashSet<Integer>();
		for (int at = 2; at < cell - 2; at++) for (int down = 2; down < cell - 2; down++) colours.add(image.getRGB(BoardOverlay.PAD + at, BoardOverlay.PAD + down));
		assertTrue("a real picture, not a drawn shape: " + colours.size(), colours.size() > 10);
	}

	@Test public void aCheerIsShownOnceEvenAfterLoggingInAgain() {
		var team = new TeamScreen();
		assertEquals(List.of("Dave"), team.update(7, "Bingo", screen(START), 1));
		assertTrue(team.canCheer(7));
		assertEquals(List.of(), team.update(7, "Bingo", screen(START), 2));
		team.clear();
		assertFalse(team.canCheer(7));
		assertEquals(List.of(), team.update(7, "Bingo", screen(START), 3));
	}

	@Test public void anOlderWebsiteOrABadBoardDrawsNothing() {
		var team = new TeamScreen();
		team.update(7, "Bingo", screen(START), 1);
		assertEquals("Whip", team.needed().get(4151));
		team.update(7, "Bingo", null, 2);
		assertNull(team.board());
		assertTrue(team.needed().isEmpty());
		team.update(7, "Bingo", screen("{\"board\":{\"rows\":900,\"columns\":2,\"cells\":[]}}"), 3);
		assertNull(team.board());
		team.update(7, "Bingo", screen("{\"board\":{\"rows\":2,\"columns\":2,\"cells\":[{\"place\":9,\"id\":1,\"name\":\"x\"},null],\"lines\":[[0,9],null]}}"), 4);
		assertEquals(4, team.board().cells.length);
		assertTrue(team.board().lines.isEmpty());
	}

	@Test public void theMouseFindsTheTileUnderIt() {
		var team = new TeamScreen();
		team.update(7, "Bingo", screen(START), 1);
		var board = team.board();
		int cell = BoardOverlay.cellSize(null, board.columns);
		assertEquals(0, BoardOverlay.placeAt(BoardOverlay.PAD, BoardOverlay.PAD, cell, board));
		assertEquals(3, BoardOverlay.placeAt(BoardOverlay.PAD + cell + BoardOverlay.GAP, BoardOverlay.PAD + cell + BoardOverlay.GAP, cell, board));
		assertEquals(-1, BoardOverlay.placeAt(0, 0, cell, board));
		assertEquals(-1, BoardOverlay.placeAt(500, 5, cell, board));
		assertEquals("Not open yet", BoardOverlay.describe(board.cells[3]));
		assertTrue(BoardOverlay.describe(board.cells[1]).contains("Team: 4 / 5"));
		assertEquals(BoardOverlay.MIN_CELL, BoardOverlay.cellSize(new Dimension(1, 1), 5));
		assertEquals(BoardOverlay.MAX_CELL, BoardOverlay.cellSize(new Dimension(5000, 1), 5));
	}

	@Test public void drawsWithAndWithoutAnimations() {
		var team = new TeamScreen();
		team.update(7, "Bingo", screen(START), 1000);
		team.update(7, "Bingo", screen(LINE), 2000);
		var image = new BufferedImage(200, 200, BufferedImage.TYPE_INT_ARGB);
		var g = image.createGraphics();
		for (boolean moving : new boolean[]{true, false}) BoardOverlay.paint(g, team.board(), 26, 2100, moving);
		CelebrationOverlay.paintRockets(g, 100, 100, 700, CelebrationOverlay.rockets(CelebrationOverlay.BOARD, true), 5);
		g.dispose();
		assertNotEquals(0, image.getRGB(10, 10));
		assertEquals(0, BoardOverlay.flash(1000, 4000, 5000, true), 0);
		assertEquals(0, BoardOverlay.flash(0, 4000, 10, true), 0);
	}
}
