package de.rettichlp.therettingtoncompanion.models;

import com.google.gson.JsonElement;
import de.rettichlp.therettingtoncompanion.chat.CustomChatTab;
import de.rettichlp.therettingtoncompanion.gui.options.list.FilteredMessageEntry.FilteredMessage;
import lombok.With;
import org.jspecify.annotations.NonNull;
import org.jspecify.annotations.Nullable;

import java.util.Set;

/**
 * Additional information about a chat message.
 *
 * @param receivedAt                  when the message was received, in milliseconds since the epoch
 * @param text                        the plain text as it was received, without timestamp and merge counter. Patterns are matched
 *                                    against this.
 * @param mergeCount                  how many identical messages this one stands for, or {@code 0} if it can't be merged
 * @param serverDomain                the domain of the server the message was received on, {@code null} outside of multiplayer
 * @param encodedContent              the serialized message for the chat log, encoded while the registries of the server it came from
 *                                    were available. {@code null} if not encoded yet.
 * @param matchingChatTabs            the custom chat tabs the message belongs to
 * @param bestMatchingFilteredMessage the filter used to highlight the message
 * @param hidden                      whether the message matches a hidden message pattern
 */
@With
public record MessageMeta(long receivedAt,
                          @NonNull String text,
                          int mergeCount,
                          @Nullable String serverDomain,
                          @Nullable JsonElement encodedContent,
                          @NonNull Set<CustomChatTab> matchingChatTabs,
                          @Nullable FilteredMessage bestMatchingFilteredMessage,
                          boolean hidden) {
}
