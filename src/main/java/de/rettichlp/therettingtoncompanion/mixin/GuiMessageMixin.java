package de.rettichlp.therettingtoncompanion.mixin;

import de.rettichlp.therettingtoncompanion.models.MessageMeta;
import de.rettichlp.therettingtoncompanion.models.MessageMetaHolder;
import net.minecraft.client.multiplayer.chat.GuiMessage;
import org.jspecify.annotations.Nullable;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.Unique;

@Mixin(GuiMessage.class)
public class GuiMessageMixin implements MessageMetaHolder {

    @Unique
    private @Nullable MessageMeta messageMeta;

    @Override
    public @Nullable MessageMeta trc$getMessageMeta() {
        return this.messageMeta;
    }

    @Override
    public void trc$setMessageMeta(MessageMeta messageMeta) {
        this.messageMeta = messageMeta;
    }
}
