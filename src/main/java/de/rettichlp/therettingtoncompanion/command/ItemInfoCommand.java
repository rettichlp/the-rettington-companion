package de.rettichlp.therettingtoncompanion.command;

import com.mojang.brigadier.CommandDispatcher;
import com.mojang.brigadier.builder.LiteralArgumentBuilder;
import com.mojang.brigadier.context.CommandContext;
import net.fabricmc.fabric.api.client.command.v2.FabricClientCommandSource;
import net.minecraft.core.component.DataComponentType;
import net.minecraft.core.component.TypedDataComponent;
import net.minecraft.nbt.Tag;
import net.minecraft.network.chat.ClickEvent;
import net.minecraft.network.chat.Component;
import net.minecraft.network.chat.HoverEvent;
import net.minecraft.network.chat.MutableComponent;
import net.minecraft.network.chat.TextColor;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.item.component.CustomModelData;
import org.jspecify.annotations.NonNull;

import java.util.Comparator;
import java.util.List;
import java.util.Optional;

import static com.mojang.brigadier.Command.SINGLE_SUCCESS;
import static de.rettichlp.therettingtoncompanion.TheRettingtonCompanion.player;
import static java.lang.String.valueOf;
import static net.minecraft.core.component.DataComponents.CUSTOM_MODEL_DATA;
import static net.minecraft.core.registries.BuiltInRegistries.DATA_COMPONENT_TYPE;
import static net.minecraft.core.registries.BuiltInRegistries.ITEM;
import static net.minecraft.nbt.NbtOps.INSTANCE;
import static net.minecraft.network.chat.Component.empty;
import static net.minecraft.network.chat.Component.literal;
import static net.minecraft.network.chat.Component.translatable;
import static net.minecraft.network.chat.Style.EMPTY;
import static net.minecraft.network.chat.TextColor.DARK_GRAY;
import static net.minecraft.network.chat.TextColor.GRAY;
import static net.minecraft.network.chat.TextColor.GREEN;
import static net.minecraft.network.chat.TextColor.YELLOW;

public class ItemInfoCommand {

    public static void registerItemInfoCommand(@NonNull CommandDispatcher<FabricClientCommandSource> dispatcher) {
        dispatcher.register(literalArgument("iteminfo")
                .executes(context -> {
                    sendItemInfo(context);
                    return SINGLE_SUCCESS;
                }));
    }

    private static void sendItemInfo(@NonNull CommandContext<FabricClientCommandSource> context) {
        FabricClientCommandSource source = context.getSource();
        ItemStack itemStack = player().getMainHandItem();

        if (itemStack.isEmpty()) {
            source.sendError(translatable("trc.message.item_info.empty_hand"));
            return;
        }

        source.sendFeedback(empty());
        source.sendFeedback(translatable("trc.message.item_info.header").withColor(TextColor.AQUA));

        sendLine(source, translatable("trc.message.item_info.id"), ITEM.getKey(itemStack.getItem()).toString());
        sendLine(source, translatable("trc.message.item_info.display_name"), itemStack.getHoverName());
        sendLine(source, translatable("trc.message.item_info.item_name"), itemStack.getItemName());
        sendLine(source, translatable("trc.message.item_info.count"), itemStack.getCount() + " / " + itemStack.getMaxStackSize());

        if (itemStack.isDamageableItem()) {
            sendLine(source, translatable("trc.message.item_info.durability"), (itemStack.getMaxDamage() - itemStack.getDamageValue()) + " / " + itemStack.getMaxDamage());
        }

        sendLine(source, translatable("trc.message.item_info.rarity"), itemStack.getRarity().name());

        CustomModelData customModelData = itemStack.get(CUSTOM_MODEL_DATA);
        if (customModelData != null) {
            sendLine(source, translatable("trc.message.item_info.custom_model_data.floats"), customModelData.floats().toString());
            sendLine(source, translatable("trc.message.item_info.custom_model_data.flags"), customModelData.flags().toString());
            sendLine(source, translatable("trc.message.item_info.custom_model_data.strings"), customModelData.strings().toString());
            sendLine(source, translatable("trc.message.item_info.custom_model_data.colors"), customModelData.colors().toString());
        }

        List<TypedDataComponent<?>> components = itemStack.getComponents().stream()
                .sorted(Comparator.comparing((TypedDataComponent<?> component) -> isItemDefault(itemStack, component))
                        .thenComparing(component -> getComponentName(component.type())))
                .toList();

        source.sendFeedback(translatable("trc.message.item_info.components", components.size()).withColor(TextColor.AQUA));

        for (TypedDataComponent<?> component : components) {
            String snbt = component.encodeValue(player().registryAccess().createSerializationContext(INSTANCE))
                    .map(Tag::toString)
                    .result()
                    .orElseGet(() -> valueOf(component.value()));

            boolean itemDefault = isItemDefault(itemStack, component);

            MutableComponent line = empty()
                    .append(literal("  " + getComponentName(component.type())).withColor(itemDefault ? GRAY : YELLOW))
                    .append(literal(": ").withColor(DARK_GRAY))
                    .append(literal(snbt).withColor(GREEN));

            source.sendFeedback(line.withStyle(EMPTY
                    .withClickEvent(new ClickEvent.CopyToClipboard(snbt))
                    .withHoverEvent(new HoverEvent.ShowText(translatable(itemDefault ? "trc.message.item_info.click_to_copy.default" : "trc.message.item_info.click_to_copy")))));
        }

        source.sendFeedback(empty());
    }

    private static void sendLine(@NonNull FabricClientCommandSource source,
                                 @NonNull MutableComponent keyComponent,
                                 @NonNull Object value) {
        Component valueComponent = value instanceof Component component ? component : literal(valueOf(value));
        source.sendFeedback(empty()
                .append(keyComponent.withColor(GRAY))
                .append(literal(": ").withColor(DARK_GRAY))
                .append(valueComponent.copy().withColor(GREEN)));
    }

    private static boolean isItemDefault(@NonNull ItemStack itemStack, @NonNull TypedDataComponent<?> component) {
        // a component is an item default if the item itself already defines exactly this value
        return component.value().equals(itemStack.getItem().components().get(component.type()));
    }

    private static @NonNull String getComponentName(@NonNull DataComponentType<?> type) {
        return Optional.ofNullable(DATA_COMPONENT_TYPE.getKey(type))
                .map(Object::toString)
                .orElse(type.toString());
    }

    // necessary for multi-version support
    private static @NonNull LiteralArgumentBuilder<FabricClientCommandSource> literalArgument(@NonNull String name) {
        return LiteralArgumentBuilder.literal(name);
    }
}
