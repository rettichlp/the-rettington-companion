package de.rettichlp.therettingtoncompanion.services;

import com.google.gson.JsonElement;
import com.google.gson.JsonParseException;
import com.google.gson.stream.JsonReader;
import com.google.gson.stream.MalformedJsonException;
import com.mojang.serialization.DynamicOps;
import de.rettichlp.therettingtoncompanion.models.ChatLogEntry;
import de.rettichlp.therettingtoncompanion.models.MessageMeta;
import net.fabricmc.loader.api.FabricLoader;
import net.minecraft.client.Minecraft;
import net.minecraft.client.multiplayer.ClientPacketListener;
import net.minecraft.client.multiplayer.chat.GuiMessage;
import net.minecraft.client.multiplayer.chat.GuiMessageSource;
import net.minecraft.client.multiplayer.chat.GuiMessageTag;
import net.minecraft.network.chat.Component;
import net.minecraft.network.chat.MutableComponent;
import org.jspecify.annotations.NonNull;
import org.jspecify.annotations.Nullable;

import java.io.EOFException;
import java.io.IOException;
import java.io.Reader;
import java.io.Writer;
import java.nio.file.AtomicMoveNotSupportedException;
import java.nio.file.Path;
import java.time.LocalDateTime;
import java.util.ArrayList;
import java.util.List;
import java.util.Optional;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.ExecutorService;

import static com.google.gson.JsonParser.parseReader;
import static com.mojang.serialization.JsonOps.INSTANCE;
import static de.rettichlp.therettingtoncompanion.TheRettingtonCompanion.LOGGER;
import static de.rettichlp.therettingtoncompanion.TheRettingtonCompanion.configuration;
import static de.rettichlp.therettingtoncompanion.utils.ChatUtils.addHistory;
import static de.rettichlp.therettingtoncompanion.utils.ChatUtils.classifyHistoryMessage;
import static de.rettichlp.therettingtoncompanion.utils.ChatUtils.getAllMessages;
import static de.rettichlp.therettingtoncompanion.utils.ChatUtils.getMessageMeta;
import static de.rettichlp.therettingtoncompanion.utils.ModUtils.GSON_COMPACT;
import static java.lang.Math.max;
import static java.nio.charset.StandardCharsets.UTF_8;
import static java.nio.file.Files.copy;
import static java.nio.file.Files.exists;
import static java.nio.file.Files.move;
import static java.nio.file.Files.newBufferedReader;
import static java.nio.file.Files.newBufferedWriter;
import static java.nio.file.StandardCopyOption.ATOMIC_MOVE;
import static java.nio.file.StandardCopyOption.REPLACE_EXISTING;
import static java.time.format.DateTimeFormatter.ofPattern;
import static java.util.concurrent.CompletableFuture.runAsync;
import static java.util.concurrent.Executors.newSingleThreadExecutor;
import static net.minecraft.client.multiplayer.chat.GuiMessageSource.SYSTEM_CLIENT;
import static net.minecraft.network.chat.Component.empty;
import static net.minecraft.network.chat.Component.literal;
import static net.minecraft.network.chat.Component.translatable;
import static net.minecraft.network.chat.ComponentSerialization.CODEC;
import static net.minecraft.network.chat.Style.EMPTY;

public class ChatLogService {

    private static final Path CHAT_LOG_PATH = FabricLoader.getInstance().getGameDir().resolve("chatlog.json");
    private static final int AUTO_SAVE_INTERVAL_TICKS = 20 * 30;
    private static final GuiMessageTag LOADED_FROM_PREVIOUS_SESSION_TAG = new GuiMessageTag(-13474666, null, translatable("trc.chat_log.indicator"), "Previous session");

    // a single thread, so writes happen in the order they were requested
    private static final ExecutorService WRITER = newSingleThreadExecutor(runnable -> {
        Thread thread = new Thread(runnable, "trc-chat-log-writer");
        thread.setDaemon(true);
        return thread;
    });

    private boolean chatLogLoaded = false;
    private volatile boolean unsavedChanges = false;
    private int ticksSinceAutoSave = 0;

    /**
     * Adds the messages of the log to the chat, behind all messages that are already there. Only does something until it succeeded once.
     *
     * @return {@code false} if the log exists but couldn't be read or backed up, in this case it must not be overwritten
     */
    public boolean loadChatLog() {
        if (this.chatLogLoaded) {
            return true;
        }

        if (!exists(CHAT_LOG_PATH)) {
            this.chatLogLoaded = true;
            return true;
        }

        List<ChatLogEntry> chatLogEntries = new ArrayList<>();
        boolean damaged = false;

        try (Reader reader = newBufferedReader(CHAT_LOG_PATH, UTF_8); JsonReader jsonReader = new JsonReader(reader)) {
            jsonReader.beginArray();
            while (jsonReader.hasNext()) {
                // parse the entries one by one, so a single broken entry or a cut off file doesn't discard everything
                Optional<ChatLogEntry> chatLogEntry = readEntry(parseReader(jsonReader));
                chatLogEntry.ifPresent(chatLogEntries::add);
                damaged |= chatLogEntry.isEmpty();
            }
            jsonReader.endArray();
        } catch (JsonParseException | IllegalStateException | EOFException | MalformedJsonException e) {
            LOGGER.error("Chat log {} is damaged, {} entries could be read", CHAT_LOG_PATH, chatLogEntries.size(), e);
            damaged = CHAT_LOG_PATH.toFile().length() > 0;
        } catch (IOException e) {
            LOGGER.error("Failed to read chat log {}, it will not be overwritten", CHAT_LOG_PATH, e);
            return false;
        }

        List<GuiMessage> messages = new ArrayList<>();
        int guiTicks = Minecraft.getInstance().gui.hud.getGuiTicks();
        int maxMessages = configuration.chat().getEffectiveMaxChatMessages();

        // only the newest messages fit into the chat
        for (ChatLogEntry chatLogEntry : chatLogEntries.subList(max(0, chatLogEntries.size() - maxMessages), chatLogEntries.size())) {
            Optional<GuiMessage> message = toMessage(chatLogEntry, guiTicks);
            message.ifPresent(messages::add);
            damaged |= message.isEmpty();
        }

        if (damaged && !backupChatLog()) {
            return false;
        }

        this.chatLogLoaded = true;
        addHistory(messages);
        LOGGER.info("Loaded {} chat messages from {}", messages.size(), CHAT_LOG_PATH);
        return true;
    }

    /**
     * Saves the chat and waits until it has been written.
     */
    public void saveChatLog() {
        save().ifPresent(CompletableFuture::join);
    }

    /**
     * Saves the chat in the background from time to time, so a crash or a killed process only loses the latest messages.
     */
    public void tick() {
        if (++this.ticksSinceAutoSave < AUTO_SAVE_INTERVAL_TICKS) {
            return;
        }

        this.ticksSinceAutoSave = 0;

        if (this.unsavedChanges) {
            save();
        }
    }

    public void markUnsavedChanges() {
        this.unsavedChanges = true;
    }

    /**
     * Serializes a message. Some parts, like the hover text of enchanted items, need the registries of the current server.
     */
    public @NonNull JsonElement encodeContent(@NonNull Component content) {
        DynamicOps<JsonElement> ops = jsonOps();

        return tryEncode(ops, content)
                // keep colors and formatting, but drop the hover texts that can't be serialized
                .or(() -> tryEncode(ops, withoutBrokenHoverEvents(ops, content)))
                .orElseGet(() -> CODEC.encodeStart(INSTANCE, literal(content.getString())).getOrThrow());
    }

    private @NonNull Optional<CompletableFuture<Void>> save() {
        if (!configuration.chat().isSaveChatLog() || getAllMessages().isEmpty() || !loadChatLog()) {
            return Optional.empty();
        }

        // the chat has the newest message first, the log the oldest one
        List<ChatLogEntry> chatLogEntries = getAllMessages().reversed().stream()
                .map(this::toChatLogEntry)
                .toList();

        this.unsavedChanges = false;
        return Optional.of(runAsync(() -> write(chatLogEntries), WRITER));
    }

    private void write(@NonNull List<ChatLogEntry> chatLogEntries) {
        Path temporaryPath = CHAT_LOG_PATH.resolveSibling(CHAT_LOG_PATH.getFileName() + ".tmp");

        try {
            try (Writer writer = newBufferedWriter(temporaryPath, UTF_8)) {
                GSON_COMPACT.toJson(chatLogEntries, writer);
            }

            try {
                move(temporaryPath, CHAT_LOG_PATH, ATOMIC_MOVE, REPLACE_EXISTING);
            } catch (AtomicMoveNotSupportedException e) {
                move(temporaryPath, CHAT_LOG_PATH, REPLACE_EXISTING);
            }

            LOGGER.debug("Saved {} chat messages to {}", chatLogEntries.size(), CHAT_LOG_PATH);
        } catch (Exception e) {
            this.unsavedChanges = true; // try again with the next auto save
            LOGGER.error("Failed to save chat log to {}", CHAT_LOG_PATH, e);
        }
    }

    private @NonNull ChatLogEntry toChatLogEntry(@NonNull GuiMessage message) {
        MessageMeta messageMeta = getMessageMeta(message);
        JsonElement content = messageMeta.encodedContent() != null ? messageMeta.encodedContent() : encodeContent(message.content());
        return new ChatLogEntry(content, message.source(), messageMeta.receivedAt(), message.content().getString(), messageMeta.text(), messageMeta.mergeCount(), messageMeta.serverDomain());
    }

    private @NonNull Optional<ChatLogEntry> readEntry(JsonElement jsonElement) {
        try {
            return Optional.ofNullable(GSON_COMPACT.fromJson(jsonElement, ChatLogEntry.class))
                    .filter(chatLogEntry -> chatLogEntry.getContent() != null);
        } catch (RuntimeException e) {
            LOGGER.warn("Skipping unreadable chat log entry: {}", jsonElement, e);
            return Optional.empty();
        }
    }

    private @NonNull Optional<GuiMessage> toMessage(@NonNull ChatLogEntry chatLogEntry, int guiTicks) {
        Component content = tryDecode(chatLogEntry.getContent()).orElse(null);
        if (content == null && chatLogEntry.getPlainContent() != null) {
            content = literal(chatLogEntry.getPlainContent());
        }

        if (content == null) {
            LOGGER.warn("Skipping chat log entry with unreadable content: {}", chatLogEntry.getContent());
            return Optional.empty();
        }

        GuiMessageSource source = chatLogEntry.getSource() != null ? chatLogEntry.getSource() : SYSTEM_CLIENT;
        GuiMessage message = new GuiMessage(guiTicks, content, null, source, LOADED_FROM_PREVIOUS_SESSION_TAG);
        // the original content is kept, so nothing gets lost if it couldn't be decoded completely with the current registries
        classifyHistoryMessage(message, chatLogEntry);
        return Optional.of(message);
    }

    private boolean backupChatLog() {
        Path backupPath = CHAT_LOG_PATH.resolveSibling(CHAT_LOG_PATH.getFileName() + ".backup-" + LocalDateTime.now().format(ofPattern("yyyyMMdd-HHmmss-SSS")));

        try {
            copy(CHAT_LOG_PATH, backupPath);
            LOGGER.warn("Not all messages of the chat log could be loaded, the original file has been saved to {}", backupPath);
            return true;
        } catch (IOException e) {
            LOGGER.error("Failed to back up the damaged chat log to {}, it will not be overwritten", backupPath, e);
            return false;
        }
    }

    private @NonNull DynamicOps<JsonElement> jsonOps() {
        ClientPacketListener connection = Minecraft.getInstance().getConnection();
        return connection != null ? connection.registryAccess().createSerializationContext(INSTANCE) : INSTANCE;
    }

    private @NonNull Optional<JsonElement> tryEncode(DynamicOps<JsonElement> ops, Component content) {
        try {
            return CODEC.encodeStart(ops, content).result();
        } catch (RuntimeException e) {
            LOGGER.debug("Failed to encode chat message: {}", content.getString(), e);
            return Optional.empty();
        }
    }

    private @NonNull Optional<Component> tryDecode(@Nullable JsonElement jsonElement) {
        try {
            return CODEC.parse(jsonOps(), jsonElement).result();
        } catch (RuntimeException e) {
            LOGGER.debug("Failed to decode chat message: {}", jsonElement, e);
            return Optional.empty();
        }
    }

    private @NonNull Component withoutBrokenHoverEvents(DynamicOps<JsonElement> ops, @NonNull Component content) {
        MutableComponent result = empty();
        content.visit((style, segment) -> {
            boolean encodable = tryEncode(ops, literal(segment).setStyle(style)).isPresent();
            result.append(literal(segment).setStyle(encodable ? style : style.withHoverEvent(null)));
            return Optional.empty();
        }, EMPTY);
        return result;
    }
}
