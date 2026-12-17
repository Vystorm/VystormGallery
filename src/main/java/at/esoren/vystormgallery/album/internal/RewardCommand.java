package at.esoren.vystormgallery.album.internal;

/**
 * One configured album reward command made ready for the console: {@code {player}} and {@code {size}} filled in,
 * outer spaces and one leading slash removed. Internal, not API. Any thread (pure function).
 */
public final class RewardCommand {
    private RewardCommand() {}

    /** The console line for {@code command}, or null when nothing is left to run. */
    public static String line(String command, String player, String size) {
        String line = command.replace("{player}", player).replace("{size}", size).strip();
        if (line.startsWith("/")) line = line.substring(1);
        return line.isEmpty() ? null : line;
    }
}
