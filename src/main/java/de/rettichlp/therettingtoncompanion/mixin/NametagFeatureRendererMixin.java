package de.rettichlp.therettingtoncompanion.mixin;

//? if <26.3 {
/*import net.minecraft.client.renderer.feature.NameTagFeatureRenderer;
*///?} else {
import net.minecraft.client.renderer.SubmitNodeCollection;
//?}
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.ModifyArg;

import static de.rettichlp.therettingtoncompanion.TheRettingtonCompanion.configuration;

//? if <26.3 {
/*@Mixin(NameTagFeatureRenderer.class)
*///?} else {
@Mixin(SubmitNodeCollection.class)
//?}
public class NametagFeatureRendererMixin {

    //? if <26.3 {
    /*@ModifyArg(method = "prepareText",
               at = @At(value = "INVOKE",
                        target = "Lnet/minecraft/client/gui/Font;prepareText(Lnet/minecraft/util/FormattedCharSequence;FFIZZI)Lnet/minecraft/client/gui/Font$PreparedText;"),
               index = 4)
    *///?} else {
    // Since 26.3 name tags are submitted as regular text, so the shadow has to be set when the name tag text is created
    @ModifyArg(method = "nameTag",
               at = @At(value = "INVOKE",
                        target = "Lnet/minecraft/client/renderer/feature/TextFeatureRenderer$Content$Text;<init>(FFLnet/minecraft/util/FormattedCharSequence;ZIII)V"),
               index = 3)
    //?}
    private static boolean trc$prepareText(boolean drawShadow) {
        return configuration.visuals().isNametagTextShadow();
    }
}
