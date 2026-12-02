package dev.zui.zlk.command;

import com.mojang.brigadier.arguments.StringArgumentType;
import com.mojang.brigadier.builder.LiteralArgumentBuilder;
import com.zenith.command.api.Command;
import com.zenith.command.api.CommandCategory;
import com.zenith.command.api.CommandContext;
import com.zenith.command.api.CommandUsage;
import com.zenith.discord.Embed;
import dev.zui.zlk.BuildConstants;
import dev.zui.zlk.ZLKPlugin;
import dev.zui.zlk.link.ZenlaceToken;

import java.time.Instant;
import java.time.ZoneOffset;
import java.time.format.DateTimeFormatter;

import static dev.zui.zlk.ZLKPlugin.PLUGIN_CONFIG;

/**
 * {@code .zLK zenlace <token>} links this proxy to a Z-UI panel. The first literal is
 * case-insensitive in ZenithProxy, so {@code .zlk} works too.
 */
public class ZLKCommand extends Command {
    private static final DateTimeFormatter FMT = DateTimeFormatter.ofPattern("yyyy-MM-dd HH:mm 'UTC'").withZone(ZoneOffset.UTC);

    @Override
    public CommandUsage commandUsage() {
        return CommandUsage.builder()
            .name("zLK")
            .category(CommandCategory.MANAGE)
            .description("""
                Z-LK (Zenith Link): links this proxy to a Z-UI panel.

                Generate a zenlace token in the panel (Proxies -> Zenlace) and run `zLK zenlace <token>`.
                The same token links any number of proxies until it expires. Once linked, the zenlace
                never expires: it reconnects by itself after restarts and updates, until the proxy is
                unlinked from the panel.
                """)
            .usageLines(
                "zenlace <token>",
                "status"
            )
            .build();
    }

    @Override
    public LiteralArgumentBuilder<CommandContext> register() {
        return command("zLK").requires(Command::validateAccountOwner)
            .executes(c -> {
                c.getSource().getEmbed().title("Z-LK Status");
            })
            .then(literal("zenlace").then(argument("token", StringArgumentType.greedyString()).executes(c -> {
                final ZenlaceToken token;
                try {
                    token = ZenlaceToken.parse(StringArgumentType.getString(c, "token"));
                } catch (IllegalArgumentException e) {
                    c.getSource().getEmbed()
                        .title("Invalid zenlace token")
                        .description(e.getMessage())
                        .errorColor();
                    return ERROR;
                }
                try {
                    var panelName = ZLKPlugin.CLIENT.enroll(token);
                    c.getSource().getEmbed()
                        .title("Zenlace established")
                        .description("This proxy is now linked to **" + panelName + "**. The link survives restarts and updates; only the panel can remove it.")
                        .addField("Panel", token.panelUrl(), false)
                        .addField("Proxy ID", String.valueOf(PLUGIN_CONFIG.zenlace.proxyId), true)
                        .successColor();
                    return OK;
                } catch (Exception e) {
                    c.getSource().getEmbed()
                        .title("Zenlace failed")
                        .description(String.valueOf(e.getMessage()))
                        .errorColor();
                    return ERROR;
                }
            })))
            .then(literal("status").executes(c -> {
                c.getSource().getEmbed().title("Z-LK Status");
            }));
    }

    @Override
    public void defaultEmbed(Embed embed) {
        var client = ZLKPlugin.CLIENT;
        var z = PLUGIN_CONFIG.zenlace;
        embed.addField("Version", BuildConstants.VERSION, true);
        if (!client.isLinked()) {
            embed.addField("Zenlace", "Not linked. Run `zLK zenlace <token>`.", false).primaryColor();
            return;
        }
        embed
            .addField("Zenlace", client.isConnected() ? "Connected" : "Reconnecting", true)
            .addField("Panel", z.panelName.isEmpty() ? z.panelUrl : z.panelName + " (" + z.panelUrl + ")", false)
            .addField("Proxy ID", String.valueOf(z.proxyId), true)
            .addField("Linked", FMT.format(Instant.ofEpochSecond(z.linkedAt)), true);
        if (client.connectedSince() != null) embed.addField("Connected since", FMT.format(client.connectedSince()), true);
        if (!client.isConnected() && !client.lastError().isEmpty()) embed.addField("Last error", client.lastError(), false);
        var d = PLUGIN_CONFIG.directives;
        if (d.holdAfterKickUntil > 0) embed.addField("betterWaking", "Hold after session end until " + FMT.format(Instant.ofEpochSecond(d.holdAfterKickUntil)), false);
        if (d.pendingConnectAt > 0) embed.addField("betterWaking", "Connect at " + FMT.format(Instant.ofEpochSecond(d.pendingConnectAt)), false);
        if (client.isConnected()) embed.successColor(); else embed.inQueueColor();
    }
}
