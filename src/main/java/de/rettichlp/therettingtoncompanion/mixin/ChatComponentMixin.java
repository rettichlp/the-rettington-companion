package de.rettichlp.therettingtoncompanion.mixin;

import com.llamalad7.mixinextras.injector.ModifyExpressionValue;
import com.llamalad7.mixinextras.injector.wrapoperation.Operation;
import com.llamalad7.mixinextras.injector.wrapoperation.WrapOperation;
import com.llamalad7.mixinextras.sugar.Local;
import com.mojang.blaze3d.platform.Window;
import de.rettichlp.therettingtoncompanion.gui.options.list.FilteredMessageEntry.FilteredMessage;
import de.rettichlp.therettingtoncompanion.models.MessageMeta;
import net.minecraft.client.Minecraft;
import net.minecraft.client.gui.components.ChatComponent;
import net.minecraft.client.multiplayer.chat.GuiMessage;
import net.minecraft.network.chat.Component;
import net.minecraft.network.chat.HoverEvent;
import net.minecraft.network.chat.MutableComponent;
import net.minecraft.resources.Identifier;
import org.jspecify.annotations.NonNull;
import org.jspecify.annotations.Nullable;
import org.spongepowered.asm.mixin.Final;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.Shadow;
import org.spongepowered.asm.mixin.Unique;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Constant;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.ModifyArgs;
import org.spongepowered.asm.mixin.injection.ModifyConstant;
import org.spongepowered.asm.mixin.injection.ModifyVariable;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfoReturnable;
import org.spongepowered.asm.mixin.injection.invoke.arg.Args;

import java.awt.Color;
import java.time.LocalDateTime;
import java.util.List;
import java.util.function.Predicate;

import static de.rettichlp.therettingtoncompanion.TheRettingtonCompanion.CHAT_PEEK_KEY;
import static de.rettichlp.therettingtoncompanion.TheRettingtonCompanion.chatLogService;
import static de.rettichlp.therettingtoncompanion.TheRettingtonCompanion.configuration;
import static de.rettichlp.therettingtoncompanion.utils.ChatUtils.classifyDeletedMarker;
import static de.rettichlp.therettingtoncompanion.utils.ChatUtils.getChatBottomHeight;
import static de.rettichlp.therettingtoncompanion.utils.ChatUtils.getMaxChatHeight;
import static de.rettichlp.therettingtoncompanion.utils.ChatUtils.getMaxChatWidth;
import static de.rettichlp.therettingtoncompanion.utils.ChatUtils.getMessageMeta;
import static de.rettichlp.therettingtoncompanion.utils.ChatUtils.getMostRecentMessage;
import static de.rettichlp.therettingtoncompanion.utils.ChatUtils.isMessageVisible;
import static de.rettichlp.therettingtoncompanion.utils.ChatUtils.registerMessage;
import static de.rettichlp.therettingtoncompanion.utils.ChatUtils.removeMergedMessage;
import static de.rettichlp.therettingtoncompanion.utils.ChatUtils.resetUnreadStates;
import static java.lang.Integer.MAX_VALUE;
import static java.lang.String.valueOf;
import static java.time.format.DateTimeFormatter.ofPattern;
import static net.minecraft.client.gui.components.ChatComponent.getHeight;
import static net.minecraft.network.chat.Component.empty;
import static net.minecraft.network.chat.Component.literal;
import static net.minecraft.network.chat.TextColor.DARK_GRAY;
import static net.minecraft.network.chat.TextColor.GRAY;
import static net.minecraft.network.chat.TextColor.YELLOW;
import static net.minecraft.sounds.SoundEvent.createVariableRangeEvent;

@Mixin(ChatComponent.class)
public abstract class ChatComponentMixin {

    @Shadow
    @Final
    private Minecraft minecraft;

    @Shadow
    @Final
    private List<GuiMessage> allMessages;

    @Shadow
    @Final
    private List<GuiMessage.Line> trimmedMessages;

    // information about the message that is currently being added
    @Unique
    private String addedText = "";

    @Unique
    private int addedMergeCount;

    @Unique
    private @Nullable GuiMessage mergedMessage;

    @Inject(method = "clearMessages", at = @At("HEAD"), cancellable = true)
    public void trc$clearMessagesHead(boolean history, CallbackInfo ci) {
        // history is true on disconnects (and server reconfigurations), false if the player clears the chat with F3 + D
        if (history) {
            this.minecraft.gui.chatListener().flushQueue(); // delayed messages belong to the connection that is closed
            chatLogService.saveChatLog();

            if (configuration.chat().isKeepMessagesOnDisconnect()) {
                ci.cancel();
                return;
            }
        }

        resetUnreadStates();
    }

    @ModifyVariable(method = "addMessage", at = @At("HEAD"), argsOnly = true, name = "contents")
    private @NonNull Component trc$addMessageHead(@NonNull Component contents) {
        MutableComponent newComponent = empty();

        if (configuration.chat().isChatTime()) {
            LocalDateTime now = LocalDateTime.now();
            String timeString = now.format(ofPattern("HH:mm:ss "));
            String dateString = now.format(ofPattern("dd.MM.yyyy"));

            newComponent
                    .append(literal(timeString).withStyle(style -> style
                            .withColor(DARK_GRAY)
                            .withHoverEvent(new HoverEvent.ShowText(literal(dateString)))));
        }

        newComponent.append(contents);

        this.addedText = contents.getString();
        // blank messages are used to structure the chat, so they are never merged
        this.addedMergeCount = this.addedText.isBlank() ? 0 : 1;
        this.mergedMessage = null;

        GuiMessage mostRecentMessage = getMostRecentMessage();
        if (configuration.chat().isMergeDuplicateMessages() && this.addedMergeCount > 0 && mostRecentMessage != null) {
            MessageMeta mostRecentMessageMeta = getMessageMeta(mostRecentMessage);

            if (mostRecentMessageMeta.mergeCount() > 0 && mostRecentMessageMeta.text().equals(this.addedText)) {
                this.mergedMessage = mostRecentMessage;
                this.addedMergeCount = mostRecentMessageMeta.mergeCount() + 1;

                newComponent
                        .append(literal(" — ").withColor(GRAY))
                        .append(literal(valueOf(this.addedMergeCount)).withColor(YELLOW));
            }
        }

        return newComponent;
    }

    // only reached if vanilla accepts the message
    @WrapOperation(method = "addMessage",
                   at = @At(value = "INVOKE",
                            target = "Lnet/minecraft/client/gui/components/ChatComponent;addMessageToDisplayQueue(Lnet/minecraft/client/multiplayer/chat/GuiMessage;)V"))
    private void trc$addMessageDisplay(ChatComponent instance, GuiMessage message, Operation<Void> original) {
        // the duplicate is only removed now that it is certain that the new message replaces it
        if (this.mergedMessage != null) {
            removeMergedMessage(this.mergedMessage);
            this.mergedMessage = null;
        }

        MessageMeta messageMeta = registerMessage(message, this.addedText, this.addedMergeCount);

        // the message is always added to the chat, but only displayed if it belongs to the current view
        if (isMessageVisible(message)) {
            original.call(instance, message);
        }

        FilteredMessage bestMatchingFilteredMessage = messageMeta.bestMatchingFilteredMessage();
        if (bestMatchingFilteredMessage != null && this.minecraft.player != null) {
            Identifier chatRegexSoundIdentifier = bestMatchingFilteredMessage.getSoundIdentifier();
            if (chatRegexSoundIdentifier != null) {
                this.minecraft.player.playSound(createVariableRangeEvent(chatRegexSoundIdentifier), 1.0f, 1.5f);
            }
        }
    }

    // vanilla builds the displayed lines here, e.g. after the chat was resized or a message was deleted
    @WrapOperation(method = "refreshTrimmedMessages",
                   at = @At(value = "INVOKE", target = "Ljava/util/function/Predicate;test(Ljava/lang/Object;)Z"))
    private boolean trc$refreshTrimmedMessagesFilter(Predicate<Object> instance,
                                                     Object message,
                                                     @NonNull Operation<Boolean> original) {
        return original.call(instance, message) && isMessageVisible((GuiMessage) message);
    }

    @WrapOperation(method = "addMessageToQueue", at = @At(value = "INVOKE", target = "Ljava/util/List;removeLast()Ljava/lang/Object;"))
    private Object trc$addMessageToQueueRemoveLast(List<?> instance, @NonNull Operation<Object> original) {
        Object removedMessage = original.call(instance);

        // the oldest messages are at the end of both lists
        while (!this.trimmedMessages.isEmpty() && this.trimmedMessages.getLast().parent() == removedMessage) {
            this.trimmedMessages.removeLast();
        }

        return removedMessage;
    }

    // vanilla limits the displayed lines, which would cut off old messages as soon as some need more than one line. The number of
    // messages is limited anyway, so this is not necessary
    @ModifyExpressionValue(method = "addMessageToDisplayQueue", at = @At(value = "CONSTANT", args = "intValue=100"))
    private int trc$addMessageToDisplayQueueExpressionValue(int hundred) {
        return MAX_VALUE;
    }

    @ModifyExpressionValue(method = { "addMessageToQueue", "addRecentChat" },
                           at = @At(value = "CONSTANT", args = "intValue=100"))
    private int trc$addMessageExpressionValue(int hundred) {
        return configuration.chat().getEffectiveMaxChatMessages();
    }

    @ModifyExpressionValue(method = "extractRenderState(Lnet/minecraft/client/gui/components/ChatComponent$ChatGraphicsAccess;IILnet/minecraft/client/gui/components/ChatComponent$DisplayMode;)V",
                           at = @At(value = "INVOKE",
                                    target = "Lnet/minecraft/util/Mth;floor(F)I"))
    private int trc$extractRenderStateExpressionValue(int original) {
        return getChatBottomHeight();
    }

    @WrapOperation(method = "getHeight()I",
                   at = @At(value = "INVOKE", target = "Lnet/minecraft/client/gui/components/ChatComponent;getHeight(D)I"))
    private int trc$getHeight(double pct, Operation<Integer> original) {
        return getHeight(CHAT_PEEK_KEY.isDown() ? this.minecraft.options.chatHeightFocused().get() : pct);
    }

    @Inject(method = "createDeletedMarker", at = @At("RETURN"))
    private static void trc$createDeletedMarkerReturn(GuiMessage message, @NonNull CallbackInfoReturnable<GuiMessage> cir) {
        classifyDeletedMarker(message, cir.getReturnValue());
    }

    @ModifyConstant(method = "getWidth(D)I", constant = @Constant(doubleValue = 280.0D))
    private static double trc$getWidthConstant(double constant) {
        Window window = Minecraft.getInstance().getWindow();
        return window == null ? constant : getMaxChatWidth(window, constant);
    }

    @ModifyConstant(method = "getHeight(D)I", constant = @Constant(doubleValue = 160.0D))
    private static double trc$getHeightConstant(double constant) {
        Window window = Minecraft.getInstance().getWindow();
        return window == null ? constant : getMaxChatHeight(window, constant);
    }

    @ModifyArgs(method = "lambda$extractRenderState$1(IILnet/minecraft/client/gui/components/ChatComponent$ChatGraphicsAccess;IFLnet/minecraft/client/multiplayer/chat/GuiMessage$Line;IF)V",
                at = @At(value = "INVOKE",
                         target = "Lnet/minecraft/client/gui/components/ChatComponent$ChatGraphicsAccess;fill(IIIII)V"))
    private static void trc$method_75802Invoke(@NonNull Args args,
                                               @Local(argsOnly = true, name = "arg5") GuiMessage.@NonNull Line arg5) {
        FilteredMessage bestMatchingFilteredMessage = getMessageMeta(arg5.parent()).bestMatchingFilteredMessage();
        if (bestMatchingFilteredMessage != null) {
            int originalColor = args.get(4);

            // extract alpha value
            int alpha = (originalColor >> 24) & 0xFF;

            Color chatRegexColor = bestMatchingFilteredMessage.getColor();
            int highlightColorWithAlpha = (alpha << 24) | (chatRegexColor.getRed() << 16) | (chatRegexColor.getGreen() << 8) | chatRegexColor.getBlue();
            args.set(4, highlightColorWithAlpha);
        }
    }
}
