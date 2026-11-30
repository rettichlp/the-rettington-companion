package de.rettichlp.therettingtoncompanion.models;

import com.google.gson.JsonElement;
import lombok.AllArgsConstructor;
import lombok.Data;
import net.minecraft.client.multiplayer.chat.GuiMessageSource;
import org.jspecify.annotations.Nullable;

@Data
@AllArgsConstructor
public class ChatLogEntry {

    private JsonElement content;
    private @Nullable GuiMessageSource source;
    private long timestamp;
    private @Nullable String plainContent; // shown if the content can't be decoded
    private @Nullable String text; // for pattern matching (no chat time and merge count)
    private int mergeCount;
    private @Nullable String serverDomain;
}
