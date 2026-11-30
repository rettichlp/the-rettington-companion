package de.rettichlp.therettingtoncompanion.integrations;

import net.fabricmc.loader.api.FabricLoader;
import net.minecraft.world.effect.MobEffectInstance;

import static de.rettichlp.therettingtoncompanion.TheRettingtonCompanion.player;
import static xaero.common.effect.Effects.NO_MINIMAP;

public class XaeroMinimapIntegration {

    private static final boolean IS_LOADED = FabricLoader.getInstance().isModLoaded("xaerominimap");

    public static void hideMinimap() {
        if (IS_LOADED) {
            player().addEffect(new MobEffectInstance(NO_MINIMAP, -1, 0, false, false, false));
        }
    }

    public static void showMinimap() {
        if (IS_LOADED) {
            player().removeEffect(NO_MINIMAP);
        }
    }
}
