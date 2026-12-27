package com.soulrend;

import com.soulrend.overhaul.visual.*;
import java.awt.Color;

/** The event companion's colours and widgets, for the bingo board, inbox and account views. */
final class SidebarLook {
	private static final VisualTheme THEME = VisualTheme.OBSIDIAN;
	static final VisualComponents VISUALS = new VisualComponents(THEME,
		new VisualTheme.Fonts(Ui.REGULAR, Ui.SMALL, Ui.BOLD));

	static final Color BACKGROUND = THEME.background, SURFACE = THEME.surface, RAISED = THEME.raised,
		BORDER = THEME.border, TEXT = THEME.text, GOLD = THEME.gold, PURPLE = THEME.purple,
		GREEN = THEME.success, RED = THEME.error;

	private SidebarLook() {}
}
