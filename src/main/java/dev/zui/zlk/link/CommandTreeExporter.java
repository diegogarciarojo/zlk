package dev.zui.zlk.link;

import com.google.gson.JsonArray;
import com.google.gson.JsonObject;
import com.mojang.brigadier.arguments.*;
import com.mojang.brigadier.tree.ArgumentCommandNode;
import com.mojang.brigadier.tree.CommandNode;
import com.mojang.brigadier.tree.LiteralCommandNode;
import com.zenith.command.api.Command;
import com.zenith.command.api.CommandContext;
import com.zenith.command.brigadier.EnumStringArgumentType;
import com.zenith.command.brigadier.ToggleArgumentType;

import java.util.Comparator;
import java.util.IdentityHashMap;
import java.util.Map;

import static com.zenith.Globals.COMMAND;
import static dev.zui.zlk.ZLKPlugin.LOG;

/**
 * Exports every registered ZenithProxy command (including other plugins' commands) as a JSON tree,
 * so the panel can build forms for commands and options it has never seen (architecture §8).
 */
public final class CommandTreeExporter {
    private static final int MAX_DEPTH = 12;

    private CommandTreeExporter() { }

    public static JsonObject export() {
        var root = new JsonObject();
        var commands = new JsonArray();
        var list = COMMAND.getCommands().stream()
            .sorted(Comparator.comparing(c -> c.commandUsage().getName().toLowerCase()))
            .toList();
        for (Command command : list) {
            try {
                commands.add(exportCommand(command));
            } catch (Throwable e) {
                LOG.debug("Unable to export command {}", command.getClass().getName(), e);
            }
        }
        root.add("commands", commands);
        root.addProperty("hash", PanelHttp.sha256Hex(commands.toString().getBytes()));
        return root;
    }

    private static JsonObject exportCommand(Command command) {
        var usage = command.commandUsage();
        var o = new JsonObject();
        o.addProperty("name", usage.getName());
        o.addProperty("category", usage.getCategory().name());
        o.addProperty("description", usage.getDescription() == null ? "" : usage.getDescription().strip());
        var lines = new JsonArray();
        usage.getUsageLines().forEach(lines::add);
        o.add("usage", lines);
        var aliases = new JsonArray();
        usage.getAliases().forEach(aliases::add);
        o.add("aliases", aliases);
        LiteralCommandNode<CommandContext> node = command.register().build();
        o.addProperty("executable", node.getCommand() != null);
        o.add("children", children(node, 0, new IdentityHashMap<>()));
        return o;
    }

    private static JsonArray children(CommandNode<CommandContext> node, int depth, Map<CommandNode<?>, Boolean> seen) {
        var arr = new JsonArray();
        if (depth > MAX_DEPTH || seen.put(node, Boolean.TRUE) != null) return arr;
        for (var child : node.getChildren()) {
            var c = new JsonObject();
            if (child instanceof LiteralCommandNode<CommandContext> lit) {
                c.addProperty("kind", "literal");
                c.addProperty("name", lit.getLiteral());
            } else if (child instanceof ArgumentCommandNode<CommandContext, ?> arg) {
                c.addProperty("kind", "argument");
                c.addProperty("name", arg.getName());
                c.add("type", argumentType(arg.getType()));
            } else {
                continue;
            }
            c.addProperty("executable", child.getCommand() != null);
            if (child.getRedirect() != null) c.addProperty("redirect", true);
            c.add("children", children(child, depth + 1, seen));
            arr.add(c);
        }
        seen.remove(node);
        return arr;
    }

    static JsonObject argumentType(ArgumentType<?> type) {
        var t = new JsonObject();
        switch (type) {
            case ToggleArgumentType ignored -> t.addProperty("type", "toggle");
            case BoolArgumentType ignored -> t.addProperty("type", "bool");
            case IntegerArgumentType i -> {
                t.addProperty("type", "integer");
                if (i.getMinimum() != Integer.MIN_VALUE) t.addProperty("min", i.getMinimum());
                if (i.getMaximum() != Integer.MAX_VALUE) t.addProperty("max", i.getMaximum());
            }
            case LongArgumentType l -> {
                t.addProperty("type", "integer");
                if (l.getMinimum() != Long.MIN_VALUE) t.addProperty("min", l.getMinimum());
                if (l.getMaximum() != Long.MAX_VALUE) t.addProperty("max", l.getMaximum());
            }
            case DoubleArgumentType d -> {
                t.addProperty("type", "number");
                if (d.getMinimum() != -Double.MAX_VALUE) t.addProperty("min", d.getMinimum());
                if (d.getMaximum() != Double.MAX_VALUE) t.addProperty("max", d.getMaximum());
            }
            case FloatArgumentType f -> {
                t.addProperty("type", "number");
                if (f.getMinimum() != -Float.MAX_VALUE) t.addProperty("min", f.getMinimum());
                if (f.getMaximum() != Float.MAX_VALUE) t.addProperty("max", f.getMaximum());
            }
            case StringArgumentType s -> t.addProperty("type", switch (s.getType()) {
                case SINGLE_WORD -> "word";
                case QUOTABLE_PHRASE -> "phrase";
                case GREEDY_PHRASE -> "greedy";
            });
            case EnumStringArgumentType e -> {
                t.addProperty("type", "enum");
                var values = new JsonArray();
                for (var v : e.getValues()) values.add(v);
                t.add("values", values);
            }
            default -> {
                t.addProperty("type", "custom");
                t.addProperty("class", type.getClass().getSimpleName());
            }
        }
        try {
            var examples = new JsonArray();
            type.getExamples().stream().limit(5).forEach(examples::add);
            if (!examples.isEmpty()) t.add("examples", examples);
        } catch (Throwable ignored) { }
        return t;
    }
}
