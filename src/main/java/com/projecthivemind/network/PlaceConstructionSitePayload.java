package com.projecthivemind.network;

import com.projecthivemind.ProjectHivemind;

import net.minecraft.core.BlockPos;
import net.minecraft.core.Direction;
import net.minecraft.network.RegistryFriendlyByteBuf;
import net.minecraft.network.codec.StreamCodec;
import net.minecraft.network.protocol.common.custom.CustomPacketPayload;

/** Client to server: a scout near this spot is to put a construction portal against this face of this block (see HiveActions#placeConstructionSite). */
public record PlaceConstructionSitePayload(BlockPos pos, Direction face) implements CustomPacketPayload {
    public static final Type<PlaceConstructionSitePayload> TYPE = new Type<>(ProjectHivemind.id("place_construction_site"));
    public static final StreamCodec<RegistryFriendlyByteBuf, PlaceConstructionSitePayload> STREAM_CODEC = StreamCodec.composite(
            BlockPos.STREAM_CODEC, PlaceConstructionSitePayload::pos,
            Direction.STREAM_CODEC, PlaceConstructionSitePayload::face,
            PlaceConstructionSitePayload::new);

    @Override
    public Type<? extends CustomPacketPayload> type() {
        return TYPE;
    }
}
