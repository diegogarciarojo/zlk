package dev.zui.zlk.link;

import com.google.gson.JsonArray;
import com.google.gson.JsonObject;
import com.zenith.command.api.CommandContext;
import com.zenith.command.api.CommandOutputHelper;
import com.zenith.command.api.CommandSource;
import com.zenith.discord.Embed;

import java.util.List;

import static com.zenith.Globals.COMMAND;
import static dev.zui.zlk.ZLKPlugin.LOG;

/** Executes ZenithProxy command lines on behalf of the panel, exactly like Discord would. */
public final class CommandRunner {
    /** The panel admin is the account owner, so the panel may run every command. */
    public static final CommandSource SOURCE = new CommandSource() {
        @Override public String name() { return "Z-UI"; }
        @Override public boolean validateAccountOwner(CommandContext ctx) { return true; }
        @Override public void logEmbed(CommandContext ctx, Embed embed) { CommandOutputHelper.logEmbedOutputToTerminal(embed); }
        @Override public void logMultiLine(List<String> multiLine) { CommandOutputHelper.logMultiLineOutputToTerminal(multiLine); }
    };

    private CommandRunner() { }

    public static JsonObject run(final String line) {
        var result = new JsonObject();
        var input = line == null ? "" : line.trim();
        if (input.startsWith(".")) input = input.substring(1);
        if (input.isEmpty()) {
            result.addProperty("ok", false);
            result.addProperty("error", "Empty command");
            return result;
        }
        try {
            var ctx = CommandContext.create(input, SOURCE);
            LOG.info("Z-UI executed command: {}", input);
            COMMAND.execute(ctx);
            var embed = ctx.getEmbed();
            if (embed.isTitlePresent()) {
                SOURCE.logEmbed(ctx, embed);
                result.add("embed", embedJson(embed));
            }
            var lines = new JsonArray();
            ctx.getMultiLineOutput().forEach(lines::add);
            result.add("lines", lines);
            result.addProperty("ok", true);
        } catch (Throwable e) {
            LOG.warn("Z-UI command failed: {}", input, e);
            result.addProperty("ok", false);
            result.addProperty("error", String.valueOf(e.getMessage()));
        }
        return result;
    }

    public static JsonObject embedJson(final Embed embed) {
        var o = new JsonObject();
        o.addProperty("title", embed.title());
        if (embed.description() != null) o.addProperty("description", embed.description());
        if (embed.url() != null) o.addProperty("url", embed.url());
        if (embed.color() != null) o.addProperty("color", String.format("#%06x", embed.color().getRGB() & 0xFFFFFF));
        if (embed.thumbnail() != null) o.addProperty("thumbnail", embed.thumbnail());
        if (embed.image() != null) o.addProperty("image", embed.image());
        if (embed.footer() != null) o.addProperty("footer", embed.footer().text());
        var fields = new JsonArray();
        for (var f : embed.fields()) {
            var jf = new JsonObject();
            jf.addProperty("name", f.name());
            jf.addProperty("value", f.value());
            jf.addProperty("inline", f.inline());
            fields.add(jf);
        }
        o.add("fields", fields);
        return o;
    }
}
