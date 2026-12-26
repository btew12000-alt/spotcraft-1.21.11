package com.spotcraft;

import com.mojang.brigadier.arguments.IntegerArgumentType;
import com.mojang.brigadier.arguments.StringArgumentType;
import com.mojang.brigadier.builder.LiteralArgumentBuilder;
import java.nio.file.*;
import java.util.concurrent.*;
import net.fabricmc.api.ClientModInitializer;
import net.fabricmc.fabric.api.client.command.v2.ClientCommandRegistrationCallback;
import net.fabricmc.fabric.api.client.command.v2.FabricClientCommandSource;
import net.fabricmc.loader.api.FabricLoader;
import net.minecraft.ChatFormatting;
import net.minecraft.client.Minecraft;
import net.minecraft.network.chat.Component;

import static net.fabricmc.fabric.api.client.command.v2.ClientCommandManager.argument;
import static net.fabricmc.fabric.api.client.command.v2.ClientCommandManager.literal;

public final class SpotCraft implements ClientModInitializer {
    private final ExecutorService worker = Executors.newSingleThreadExecutor(r -> {
        Thread t = new Thread(r, "SpotCraft");
        t.setDaemon(true);
        return t;
    });
    private LocalMusic local;

    private interface Job { String run() throws Exception; }

    @Override
    public void onInitializeClient() {
        try {
            Path dir = Files.createDirectories(FabricLoader.getInstance().getConfigDir().resolve("spotcraft"));
            local = new LocalMusic(dir, SpotCraft::say);
        } catch (Exception e) {
            throw new RuntimeException("SpotCraft could not start", e);
        }
        ClientCommandRegistrationCallback.EVENT.register((dispatcher, context) -> {
            var music = literal("music").executes(c -> help());

            text(music, "play", local::play);
            text(music, "queue", local::enqueue);
            text(music, "save", local::save);
            text(music, "playlist", local::playPlaylist);
            text(music, "url", local::url);

            plain(music, "pause", local::pause);
            plain(music, "resume", local::resume);
            plain(music, "stop", local::stop);
            plain(music, "next", local::next);
            plain(music, "back", local::previous);
            plain(music, "now", local::now);
            plain(music, "like", () -> local.save("liked"));
            plain(music, "list", () -> {
                var names = local.files().stream().map(f -> Path.of(f).getFileName().toString()).toList();
                return names.isEmpty() ? "Put mp3/wav files in " + local.music : String.join(", ", names);
            });

            seek(music, "forward", 1);
            seek(music, "backward", -1);

            music.then(literal("volume").then(argument("percent", IntegerArgumentType.integer(0, 100)).executes(c -> {
                int v = IntegerArgumentType.getInteger(c, "percent");
                return run(() -> local.setVolume(v));
            })));
            // /music <song name>
            music.then(argument("song", StringArgumentType.greedyString()).executes(c -> {
                String q = StringArgumentType.getString(c, "song");
                return run(() -> local.play(q));
            }));
            dispatcher.register(music);
        });
    }

    private void text(LiteralArgumentBuilder<FabricClientCommandSource> root, String name, TextJob job) {
        root.then(literal(name).then(argument("value", StringArgumentType.greedyString()).executes(c -> {
            String value = StringArgumentType.getString(c, "value");
            return run(() -> job.run(value));
        })));
    }

    private interface TextJob { String run(String value) throws Exception; }

    private void plain(LiteralArgumentBuilder<FabricClientCommandSource> root, String name, Job job) {
        root.then(literal(name).executes(c -> run(job)));
    }

    private void seek(LiteralArgumentBuilder<FabricClientCommandSource> root, String name, int sign) {
        root.then(literal(name)
                .executes(c -> run(() -> local.seek(sign * 10)))
                .then(argument("seconds", IntegerArgumentType.integer(1, 3600)).executes(c -> {
                    int s = sign * IntegerArgumentType.getInteger(c, "seconds");
                    return run(() -> local.seek(s));
                })));
    }

    private int run(Job job) {
        worker.submit(() -> {
            try {
                say(job.run());
            } catch (Exception e) {
                say("Error: " + e.getMessage());
            }
        });
        return 1;
    }

    private int help() {
        say("/music <song> | pause resume stop next back | forward/backward [sec] | volume 0-100 | now | queue <song>");
        say("save <playlist> | playlist <name> | like | list | url <mp3 link>");
        return 1;
    }

    private static void show(Component message) {
        Minecraft mc = Minecraft.getInstance();
        mc.execute(() -> {
            if (mc.player != null) mc.player.displayClientMessage(message, false);
        });
    }

    private static void say(String s) {
        show(Component.literal("[Music] ").withStyle(ChatFormatting.GREEN)
                .append(Component.literal(s).withStyle(ChatFormatting.WHITE)));
    }
}
