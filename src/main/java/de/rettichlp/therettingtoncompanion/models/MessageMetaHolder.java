package de.rettichlp.therettingtoncompanion.models;

import org.jspecify.annotations.Nullable;

/**
 * Implemented by vanilla chat messages through {@code GuiMessageMixin}. Keeping the information on the message itself means it can never
 * get out of sync with the message list of the chat.
 */
public interface MessageMetaHolder {

    @Nullable MessageMeta trc$getMessageMeta();

    void trc$setMessageMeta(MessageMeta messageMeta);
}
