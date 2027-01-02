package dev.argos.spike;

import java.util.ArrayList;
import java.util.List;
import org.connectbot.terminal.PackedCells;
import org.connectbot.terminal.TerminalEmulator;
import org.connectbot.terminal.TerminalEmulatorImpl;
import org.connectbot.terminal.TerminalLine;
import org.connectbot.terminal.TerminalSnapshot;

/**
 * What the terminal's screen holds and where its cursor is. termlib keeps both to its own
 * Kotlin module; they are public to Java, so this one file is in Java. It names them as
 * they are called in the version used: another version that moves them stops the build here.
 */
final class TerminalCells {
    private TerminalCells() {}

    /** The screen as last drawn from the program's output, without the history above it. */
    static ScreenText read(TerminalEmulator emulator) {
        TerminalSnapshot now = ((TerminalEmulatorImpl) emulator).getSnapshot$lib().getValue();
        List<List<String>> rows = new ArrayList<>();
        for (TerminalLine line : now.getLines()) {
            PackedCells cells = line.getCells();
            int columns = cells.getSize();
            List<String> row = new ArrayList<>(columns);
            for (int column = 0; column < columns; column++) {
                if (cells.width(column) == 0) {
                    row.add("");
                } else {
                    row.add(cells.blank(column) ? " " : cells.text(column, column + 1));
                }
            }
            rows.add(row);
        }
        return new ScreenText(rows, new Cell(now.getCursorCol(), now.getCursorRow()), now.getCursorVisible());
    }
}
