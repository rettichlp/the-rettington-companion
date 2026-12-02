package de.rettichlp.therettingtoncompanion.utils;

import com.google.gson.JsonElement;
import com.mojang.blaze3d.platform.Window;
import de.rettichlp.therettingtoncompanion.chat.AbstractChatTab;
import de.rettichlp.therettingtoncompanion.chat.AddChatTab;
import de.rettichlp.therettingtoncompanion.chat.CustomChatTab;
import de.rettichlp.therettingtoncompanion.chat.DefaultChatTab;
import de.rettichlp.therettingtoncompanion.gui.ChatTabButton;
import de.rettichlp.therettingtoncompanion.gui.options.list.FilteredMessageEntry.FilteredMessage;
import de.rettichlp.therettingtoncompanion.mixin.ChatComponentAccessor;
import de.rettichlp.therettingtoncompanion.models.ChatLogEntry;
import de.rettichlp.therettingtoncompanion.models.MessageMeta;
import de.rettichlp.therettingtoncompanion.models.MessageMetaHolder;
import net.minecraft.client.Minecraft;
import net.minecraft.client.Options;
import net.minecraft.client.gui.components.ChatComponent;
import net.minecraft.client.gui.navigation.ScreenRectangle;
import net.minecraft.client.multiplayer.chat.GuiMessage;
import org.jspecify.annotations.NonNull;
import org.jspecify.annotations.Nullable;

import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.Set;
import java.util.regex.Pattern;
import java.util.regex.PatternSyntaxException;

import static de.rettichlp.therettingtoncompanion.TheRettingtonCompanion.chatLogService;
import static de.rettichlp.therettingtoncompanion.TheRettingtonCompanion.configuration;
import static de.rettichlp.therettingtoncompanion.TheRettingtonCompanion.player;
import static de.rettichlp.therettingtoncompanion.gui.options.list.FilteredMessageEntry.FilteredMessage.getBestMatchingFilteredMessage;
import static de.rettichlp.therettingtoncompanion.gui.options.list.HiddenMessageEntry.HiddenMessage.shouldBeHidden;
import static de.rettichlp.therettingtoncompanion.utils.ModUtils.getCurrentServerBaseDomain;
import static java.lang.Math.max;
import static java.lang.Math.min;
import static java.lang.System.currentTimeMillis;
import static java.util.Optional.ofNullable;
import static java.util.regex.Pattern.CASE_INSENSITIVE;
import static java.util.regex.Pattern.compile;
import static java.util.stream.Collectors.toUnmodifiableSet;
import static net.minecraft.client.gui.components.ChatComponent.getHeight;
import static net.minecraft.client.gui.components.ChatComponent.getWidth;
import static net.minecraft.util.Mth.ceil;
import static net.minecraft.util.Mth.floor;
import static net.minecraft.world.entity.ai.attributes.Attributes.MAX_HEALTH;

public class ChatUtils {

    public static final List<ChatTabButton> CHAT_TAB_BUTTONS = new ArrayList<>();
    public static final DefaultChatTab DEFAULT_CHAT_TAB = new DefaultChatTab();
    public static final AddChatTab ADD_CHAT_TAB = new AddChatTab();

    public static AbstractChatTab FOCUSED_CHAT_TAB = DEFAULT_CHAT_TAB;

    // regex compilation is comparatively expensive, and these patterns (chat tabs, filtered/hidden messages) are matched against every
    // chat message as it's classified, so recompiling the same pattern string on every single match call causes noticeable lag
    private static final Map<String, Optional<Pattern>> COMPILED_PATTERN_CACHE = new HashMap<>();
    private static final Pattern TIMESTAMP_PATTERN = compile("^\\d{2}:\\d{2}:\\d{2} ");

    // the content of the chat search field, empty if the chat is not searched
    private static String searchPattern = "";

    public static @NonNull List<AbstractChatTab> getAllChatTabs() {
        List<AbstractChatTab> allChatTabs = new ArrayList<>();
        allChatTabs.add(DEFAULT_CHAT_TAB);
        configuration.chat().getChatTabs().stream()
                .filter(CustomChatTab::isAvailableOnCurrentServer)
                .forEach(allChatTabs::add);
        return allChatTabs;
    }

    public static double getMaxChatWidth(Window window, double defaultChatWidth) {
        return !configuration.chat().isOptimizedChat()
                ? defaultChatWidth
                : window.getGuiScaledWidth() / 2.0 - 40 - 12; // minus min width; I don't know from where the offset of 12 comes
    }

    public static double getMaxChatHeight(Window window, double defaultChatHeight) {
        return !configuration.chat().isOptimizedChat()
                ? defaultChatHeight
                : window.getGuiScaledHeight() / 2.0 - 20; // minus min height
    }

    public static int getChatBottomHeight() {
        Minecraft minecraft = Minecraft.getInstance();

        if (!configuration.chat().isOptimizedChat()) {
            return floor((minecraft.getWindow().getGuiScaledHeight() - 40) / minecraft.options.chatScale().get());
        }

        int yLineBase = minecraft.getWindow().getGuiScaledHeight() - 39;
        float maxHealth = max((float) player().getAttributeValue(MAX_HEALTH), player().getHealth());
        int totalAbsorption = ceil(player().getAbsorptionAmount());
        int numHealthRows = ceil((maxHealth + (float) totalAbsorption) / 2.0F / 10.0F);
        int healthRowHeight = max(10 - (numHealthRows - 2), 3);
        int yLineArmor = yLineBase - (numHealthRows - 1) * healthRowHeight - 10;
        int yLineChatBottom = player().getArmorValue() > 0 ? yLineArmor : yLineArmor + 10;
        return min(minecraft.getWindow().getGuiScaledHeight() - 47, yLineChatBottom); // same height as empty inventory slot count
    }

    public static int getChatTopHeight() {
        Options options = Minecraft.getInstance().options;
        int lineHeight = 9;
        int maxVisibleLines = getHeight(options.chatHeightFocused().get()) / lineHeight;
        int visibleLines = min(getTrimmedMessages().size(), maxVisibleLines);
        return getChatBottomHeight() - visibleLines * lineHeight;
    }

    public static int getChatLeft() {
        return 2; // 2 because indicator offset
    }

    public static int getChatRight() {
        Options options = Minecraft.getInstance().options;
        return getWidth(options.chatWidth().get()) + 12; // I don't know from where the offset of 12 comes
    }

    /**
     * Whether the message is shown in the chat box. The chat itself always contains all messages, hidden messages, chat tabs and the
     * chat search only decide which ones are displayed.
     */
    public static boolean isMessageVisible(@NonNull GuiMessage guiMessage) {
        MessageMeta messageMeta = getMessageMeta(guiMessage);
        return !messageMeta.hidden() && isInChatTab(messageMeta, FOCUSED_CHAT_TAB) && matchesSearch(guiMessage);
    }

    public static @NonNull MessageMeta getMessageMeta(@NonNull GuiMessage message) {
        MessageMeta messageMeta = ((MessageMetaHolder) (Object) message).trc$getMessageMeta();

        // the message was not added through the usual way, e.g. by another mod
        if (messageMeta == null) {
            messageMeta = createMessageMeta(currentTimeMillis(), removeTimestamp(message.content().getString()), 0, getCurrentServerBaseDomain(), null);
            setMessageMeta(message, messageMeta);
        }

        return messageMeta;
    }

    /**
     * Classifies a newly received message and updates the unread counters of the chat tabs.
     *
     * @param message    the message as it is shown in the chat
     * @param text       the plain text as it was received, without timestamp and merge counter
     * @param mergeCount how many identical messages this one stands for, or {@code 0} if it can't be merged
     */
    public static @NonNull MessageMeta registerMessage(@NonNull GuiMessage message, @NonNull String text, int mergeCount) {
        // encode right away, the registries of the server may not be available anymore when the log is saved
        JsonElement encodedContent = configuration.chat().isSaveChatLog() ? chatLogService.encodeContent(message.content()) : null;
        MessageMeta messageMeta = createMessageMeta(currentTimeMillis(), text, mergeCount, getCurrentServerBaseDomain(), encodedContent);
        setMessageMeta(message, messageMeta);
        chatLogService.markUnsavedChanges();

        if (!messageMeta.hidden()) {
            increaseUnreadCounts(messageMeta);
        }

        return messageMeta;
    }

    public static void classifyHistoryMessage(@NonNull GuiMessage message, @NonNull ChatLogEntry chatLogEntry) {
        String text = chatLogEntry.getText() != null ? chatLogEntry.getText() : removeTimestamp(message.content().getString());
        setMessageMeta(message, createMessageMeta(chatLogEntry.getTimestamp(), text, chatLogEntry.getMergeCount(), chatLogEntry.getServerDomain(), chatLogEntry.getContent()));
    }

    /**
     * Gives the placeholder of a message that was deleted by the server the same place as the original one.
     */
    public static void classifyDeletedMarker(@NonNull GuiMessage original, @NonNull GuiMessage marker) {
        setMessageMeta(marker, getMessageMeta(original)
                .withText(marker.content().getString())
                .withMergeCount(0)
                .withEncodedContent(null)
                .withBestMatchingFilteredMessage(null));
        chatLogService.markUnsavedChanges();
    }

    /**
     * Adds messages of a previous session, which are older than all messages already in the chat.
     *
     * @param messages the messages, the oldest one first
     */
    public static void addHistory(@NonNull List<GuiMessage> messages) {
        List<GuiMessage> allMessages = getAllMessages();
        int maxMessages = configuration.chat().getEffectiveMaxChatMessages();

        // the chat has the newest message first
        for (GuiMessage message : messages.reversed()) {
            if (allMessages.size() >= maxMessages) {
                break;
            }

            allMessages.addLast(message);
        }

        refreshTrimmedMessages();
    }

    public static @Nullable GuiMessage getMostRecentMessage() {
        return getAllMessages().stream()
                .filter(message -> !getMessageMeta(message).hidden())
                .findFirst()
                .orElse(null);
    }

    /**
     * Removes the most recent message, which gets replaced by a new one that includes it.
     */
    public static void removeMergedMessage(@NonNull GuiMessage message) {
        MessageMeta messageMeta = getMessageMeta(message);

        // as the message is the most recent one, it is one of the unread messages of every tab that has some
        getAllChatTabs().stream()
                .filter(chatTab -> chatTab.getUnreadCount() > 0 && isInChatTab(messageMeta, chatTab))
                .forEach(chatTab -> chatTab.setUnreadCount(chatTab.getUnreadCount() - 1));

        removeMessage(message);
    }

    /**
     * Applies changed chat tabs, filtered and hidden messages to all messages that are already in the chat.
     */
    public static void rebuildMessageClassification() {
        getAllMessages().forEach(message -> {
            MessageMeta messageMeta = getMessageMeta(message);
            setMessageMeta(message, createMessageMeta(messageMeta.receivedAt(), messageMeta.text(), messageMeta.mergeCount(), messageMeta.serverDomain(), messageMeta.encodedContent()));
        });
        refreshTrimmedMessages();
    }

    public static void setSearchPattern(@NonNull String pattern) {
        // this is called every time the chat is opened or closed, rebuilding all lines is expensive with many messages
        if (searchPattern.equals(pattern)) {
            return;
        }

        searchPattern = pattern;
        applyFocusedChatTabMessages();
    }

    public static void resetUnreadStates() {
        DEFAULT_CHAT_TAB.clearUnreadState();
        configuration.chat().getChatTabs().forEach(AbstractChatTab::clearUnreadState);
    }

    public static void applyFocusedChatTabMessages() {
        // the old scroll position may be behind the end of the new list
        Minecraft.getInstance().gui.hud.getChat().resetChatScroll();
        refreshTrimmedMessages();
    }

    public static boolean isValidPattern(@NonNull String pattern) {
        // a blank pattern has to be accepted, otherwise an input field couldn't be cleared
        return pattern.isBlank() || compiledPattern(pattern).isPresent();
    }

    public static Optional<Pattern> compiledPattern(String patternString) {
        if (patternString == null || patternString.isBlank()) {
            return Optional.empty();
        }

        return COMPILED_PATTERN_CACHE.computeIfAbsent(patternString, s -> {
            try {
                return Optional.of(compile(s, CASE_INSENSITIVE));
            } catch (PatternSyntaxException e) {
                return Optional.empty();
            }
        });
    }

    public static List<GuiMessage> getAllMessages() {
        ChatComponent chat = Minecraft.getInstance().gui.hud.getChat();
        return ((ChatComponentAccessor) chat).getAllMessages();
    }

    public static List<GuiMessage.Line> getTrimmedMessages() {
        ChatComponent chat = Minecraft.getInstance().gui.hud.getChat();
        return ((ChatComponentAccessor) chat).getTrimmedMessages();
    }

    public static int getChatScrollbarPos() {
        ChatComponent chat = Minecraft.getInstance().gui.hud.getChat();
        return ((ChatComponentAccessor) chat).getChatScrollbarPos();
    }

    public static void refreshTrimmedMessages() {
        ChatComponent chat = Minecraft.getInstance().gui.hud.getChat();
        ((ChatComponentAccessor) chat).invokeRefreshTrimmedMessages();
    }

    public static @Nullable GuiMessage getHoveredGuiMessage(double mouseX, double mouseY) {
        return ofNullable(getHoveredGuiMessageLine(mouseX, mouseY))
                .map(GuiMessage.Line::parent)
                .orElse(null);
    }

    public static GuiMessage.@Nullable Line getHoveredGuiMessageLine(double mouseX, double mouseY) {
        int entryHeight = 9;
        Options options = Minecraft.getInstance().options;
        int chatWidth = getWidth(options.chatWidth().get());
        int chatHeight = getHeight(options.chatHeightFocused().get());

        // verify mouseX
        if (mouseX < getChatLeft() || mouseX > chatWidth) {
            return null;
        }

        // verify mouseY
        if (mouseY < (getChatBottomHeight() - chatHeight) || mouseY > getChatBottomHeight()) {
            return null;
        }

        int currentLineIndex = getChatScrollbarPos();
        while (currentLineIndex < getTrimmedMessages().size()) {
            int lineYStart = getChatBottomHeight() - (currentLineIndex - getChatScrollbarPos() + 1) * entryHeight;
            int lineYEnd = getChatBottomHeight() - (currentLineIndex - getChatScrollbarPos()) * entryHeight;

            if (mouseY >= lineYStart && mouseY <= lineYEnd) {
                return getTrimmedMessages().get(currentLineIndex);
            }

            currentLineIndex++;
        }

        return null;
    }

    /**
     * The y coordinate of the divider line separating the messages that were unread.
     */
    public static @Nullable Integer getUnreadDividerY() {
        AbstractChatTab focusedChatTab = FOCUSED_CHAT_TAB;
        if (focusedChatTab.getUnreadCount() <= 0) {
            return null;
        }

        GuiMessage lastSeenParent = null;
        int distinctMessageCount = 0;

        for (GuiMessage.Line line : getTrimmedMessages()) {
            GuiMessage parent = line.parent();
            if (parent == lastSeenParent) {
                continue;
            }

            lastSeenParent = parent;
            distinctMessageCount++;

            // the first already-read message (right after the unread ones) marks where the divider belongs
            if (distinctMessageCount == focusedChatTab.getUnreadCount() + 1) {
                ScreenRectangle bounds = getGuiMessageBounds(parent, 9);
                // hide the divider if it would be drawn above the chat area (e.g. more messages unread than visible in the chat)
                return bounds == null || bounds.bottom() < getChatTopHeight() ? null : bounds.bottom();
            }
        }

        return null;
    }

    /**
     * @return the area of the message in the chat box, {@code null} if it is not displayed (anymore)
     */
    public static @Nullable ScreenRectangle getGuiMessageBounds(GuiMessage guiMessage, int entryHeight) {
        // get all lines for this GuiMessage
        List<GuiMessage.Line> lines = getTrimmedMessages().stream()
                .filter(l -> l.parent() == guiMessage)
                .toList();

        if (lines.isEmpty()) {
            return null;
        }

        // get boundary lines and indexes
        GuiMessage.Line bottomLine = lines.getFirst();
        int bottomLineIndex = getTrimmedMessages().indexOf(bottomLine);
        GuiMessage.Line topLine = lines.getLast();
        int topLineIndex = getTrimmedMessages().indexOf(topLine);

        int scrollOffset = getChatScrollbarPos();

        // get boundary values
        int bottom = getChatBottomHeight() - bottomLineIndex * entryHeight + scrollOffset * entryHeight;
        int top = getChatBottomHeight() - (topLineIndex + 1) * entryHeight + scrollOffset * entryHeight;

        return new ScreenRectangle(getChatLeft(), top, getChatRight() - getChatLeft(), bottom - top);
    }

    private static void removeMessage(@NonNull GuiMessage message) {
        // compare identities, two messages with the same content are equal
        getAllMessages().removeIf(m -> m == message);
        getTrimmedMessages().removeIf(line -> line.parent() == message);
    }

    private static void setMessageMeta(@NonNull GuiMessage message, @NonNull MessageMeta messageMeta) {
        ((MessageMetaHolder) (Object) message).trc$setMessageMeta(messageMeta);
    }

    private static @NonNull MessageMeta createMessageMeta(long receivedAt,
                                                          @NonNull String text,
                                                          int mergeCount,
                                                          @Nullable String serverDomain,
                                                          @Nullable JsonElement encodedContent) {
        boolean hidden = shouldBeHidden(text).isPresent();

        Set<CustomChatTab> matchingChatTabs = configuration.chat().getChatTabs().stream()
                .filter(_ -> !hidden) // hidden messages are not assigned to any chat tab
                .filter(chatTab -> chatTab.isAvailableOn(serverDomain))
                .filter(chatTab -> chatTab.matches(text))
                .collect(toUnmodifiableSet());

        // a hidden message can never match a filter
        FilteredMessage bestMatchingFilteredMessage = hidden ? null : getBestMatchingFilteredMessage(text);

        return new MessageMeta(receivedAt, text, mergeCount, serverDomain, encodedContent, matchingChatTabs, bestMatchingFilteredMessage, hidden);
    }

    // every message that is not hidden is part of at least one available chat tab, the default tab catches all others
    private static boolean isInChatTab(@NonNull MessageMeta messageMeta, @NonNull AbstractChatTab chatTab) {
        return chatTab instanceof CustomChatTab customChatTab
                ? messageMeta.matchingChatTabs().contains(customChatTab)
                : messageMeta.matchingChatTabs().stream().noneMatch(CustomChatTab::isAvailableOnCurrentServer);
    }

    private static boolean matchesSearch(@NonNull GuiMessage message) {
        return searchPattern.isBlank() || compiledPattern(searchPattern)
                .map(pattern -> pattern.matcher(message.content().getString()).find())
                .orElse(false);
    }

    private static void increaseUnreadCounts(@NonNull MessageMeta messageMeta) {
        getAllChatTabs().stream()
                .filter(chatTab -> chatTab != FOCUSED_CHAT_TAB && isInChatTab(messageMeta, chatTab))
                .forEach(chatTab -> {
                    chatTab.setUnreadCount(chatTab.getUnreadCount() + 1);

                    if (messageMeta.bestMatchingFilteredMessage() != null) {
                        chatTab.setFilterTriggered(true);
                    }
                });
    }

    private static @NonNull String removeTimestamp(@NonNull String message) {
        return TIMESTAMP_PATTERN.matcher(message).replaceFirst("");
    }
}
