package com.projecthivemind.network;

import com.projecthivemind.ProjectHivemind;

import net.minecraft.core.BlockPos;
import net.minecraft.core.Direction;
import net.minecraft.network.RegistryFriendlyByteBuf;
import net.minecraft.network.codec.ByteBufCodecs;
import net.minecraft.network.codec.StreamCodec;
import net.minecraft.network.protocol.common.custom.CustomPacketPayload;

/**
 * Client to server, about the dehydrators of the Blocks tab. {@code op} 0: a new one at the face {@code face} of the block {@code pos}; 1: remove the
 * one at {@code pos}; 2: put the collector {@code unit} on the one at {@code pos}; 3: take the collector off it.
 */
public record DehydratorOrderPayload(int op, BlockPos pos, Direction face, int unit) implements CustomPacketPayload {
    public static final Type<DehydratorOrderPayload> TYPE = new Type<>(ProjectHivemind.id("dehydrator_order"));
    public static final StreamCodec<RegistryFriendlyByteBuf, DehydratorOrderPayload> STREAM_CODEC = StreamCodec.composite(
            ByteBufCodecs.VAR_INT, DehydratorOrderPayload::op,
            BlockPos.STREAM_CODEC, DehydratorOrderPayload::pos,
            Direction.STREAM_CODEC, DehydratorOrderPayload::face,
            ByteBufCodecs.VAR_INT, DehydratorOrderPayload::unit,
            DehydratorOrderPayload::new);

    @Override
    public Type<? extends CustomPacketPayload> type() {
        return TYPE;
    }
}
