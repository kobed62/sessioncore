package com.decalf.sessioncore.fabric.network;

import com.mojang.datafixers.util.Function3;
import net.minecraft.network.RegistryFriendlyByteBuf;
import net.minecraft.network.codec.ByteBufCodecs;
import net.minecraft.network.codec.StreamCodec;
import net.minecraft.network.protocol.common.custom.CustomPacketPayload;
import net.minecraft.resources.Identifier;

import java.util.Objects;

/** Closed, content-free S2C audio cue. The server targets only the intended recipient. */
public record PresentationSoundPayloadV1(Operation operation, Cue cue, long sequence)
		implements CustomPacketPayload {
	public static final Type<PresentationSoundPayloadV1> TYPE =
			new Type<>(Identifier.fromNamespaceAndPath("sessioncore", "presentation_sound_v1"));

	private static final StreamCodec<RegistryFriendlyByteBuf, Operation> OPERATION_CODEC =
			StreamCodec.of((buffer, operation) -> ByteBufCodecs.VAR_INT.encode(buffer, operation.wireId()),
					buffer -> Operation.fromWireId(ByteBufCodecs.VAR_INT.decode(buffer)));
	private static final StreamCodec<RegistryFriendlyByteBuf, Cue> CUE_CODEC =
			StreamCodec.of((buffer, cue) -> ByteBufCodecs.VAR_INT.encode(buffer, cue.wireId()),
					buffer -> Cue.fromWireId(ByteBufCodecs.VAR_INT.decode(buffer)));

	public static final StreamCodec<RegistryFriendlyByteBuf, PresentationSoundPayloadV1> CODEC =
			StreamCodec.composite(OPERATION_CODEC, PresentationSoundPayloadV1::operation,
					CUE_CODEC, PresentationSoundPayloadV1::cue,
					ByteBufCodecs.VAR_LONG, PresentationSoundPayloadV1::sequence,
					(Function3<Operation, Cue, Long, PresentationSoundPayloadV1>) PresentationSoundPayloadV1::new);

	public PresentationSoundPayloadV1 {
		Objects.requireNonNull(operation, "operation");
		Objects.requireNonNull(cue, "cue");
		if (sequence <= 0) throw new IllegalArgumentException("Connection-local sequence must be positive");
	}

	@Override public Type<PresentationSoundPayloadV1> type() { return TYPE; }

	public enum Operation {
		PLAY(0), STOP(1);
		private final int wireId;
		Operation(int wireId) { this.wireId = wireId; }
		int wireId() { return wireId; }
		static Operation fromWireId(int wireId) {
			return switch (wireId) {
				case 0 -> PLAY;
				case 1 -> STOP;
				default -> throw new IllegalArgumentException("Unknown sound operation " + wireId);
			};
		}
	}

	public enum Cue {
		ROLE_SUSPENSE(0), ROLE_REVEAL(1), SECRET_TASK(2);
		private final int wireId;
		Cue(int wireId) { this.wireId = wireId; }
		int wireId() { return wireId; }
		static Cue fromWireId(int wireId) {
			return switch (wireId) {
				case 0 -> ROLE_SUSPENSE;
				case 1 -> ROLE_REVEAL;
				case 2 -> SECRET_TASK;
				default -> throw new IllegalArgumentException("Unknown presentation sound cue " + wireId);
			};
		}
	}
}
