package dev.zui.zlk;

import com.zenith.plugin.api.Plugin;
import com.zenith.plugin.api.PluginAPI;
import com.zenith.plugin.api.ZenithProxyPlugin;
import dev.zui.zlk.command.ZLKCommand;
import dev.zui.zlk.link.DirectiveExecutor;
import dev.zui.zlk.link.ZenlaceClient;
import dev.zui.zlk.module.ZenlaceModule;
import net.kyori.adventure.text.logger.slf4j.ComponentLogger;

import java.util.UUID;

import static com.zenith.Globals.saveConfigAsync;

@Plugin(
    id = BuildConstants.PLUGIN_ID,
    version = BuildConstants.VERSION,
    description = "Z-LK (Zenith Link): links ZenithProxy to the Z-UI panel",
    url = "https://github.com/diegogarciarojo/zlk",
    authors = {"Z-UI"},
    mcVersions = {BuildConstants.MC_VERSION}
)
public class ZLKPlugin implements ZenithProxyPlugin {
    public static ZLKConfig PLUGIN_CONFIG;
    public static ComponentLogger LOG;
    public static ZenlaceClient CLIENT;

    @Override
    public void onLoad(PluginAPI pluginAPI) {
        LOG = pluginAPI.getLogger();
        PLUGIN_CONFIG = pluginAPI.registerConfig(BuildConstants.PLUGIN_ID, ZLKConfig.class);
        if (PLUGIN_CONFIG.instanceId == null || PLUGIN_CONFIG.instanceId.isBlank()) {
            PLUGIN_CONFIG.instanceId = UUID.randomUUID().toString();
            saveConfigAsync();
        }
        var directives = new DirectiveExecutor();
        CLIENT = new ZenlaceClient();
        pluginAPI.registerModule(new ZenlaceModule(CLIENT, directives));
        pluginAPI.registerCommand(new ZLKCommand());
        CLIENT.start(directives);
        Runtime.getRuntime().addShutdownHook(new Thread(CLIENT::shutdown, "Z-LK shutdown"));
        LOG.info("Z-LK {} loaded ({})", BuildConstants.VERSION, CLIENT.isLinked() ? "zenlace configured" : "not linked yet");
    }
}
