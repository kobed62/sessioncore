package com.decalf.sessioncore.fabric.network;

import com.mojang.datafixers.util.Function3;
import net.minecraft.core.UUIDUtil;
import net.minecraft.network.RegistryFriendlyByteBuf;
import net.minecraft.network.codec.ByteBufCodecs;
import net.minecraft.network.codec.StreamCodec;
import net.minecraft.network.protocol.common.custom.CustomPacketPayload;
import net.minecraft.resources.Identifier;

import java.util.Objects;
import java.util.UUID;

/** Closed, content-free S2C presentation event. Assignment text and recipients stay server-side. */
public record TaskPresentationPayloadV1(Operation operation, UUID assignmentId, long sequence)
		implements CustomPacketPayload {
	public static final Type<TaskPresentationPayloadV1> TYPE =
			new Type<>(Identifier.fromNamespaceAndPath("sessioncore", "task_presentation_v1"));

	private static final StreamCodec<RegistryFriendlyByteBuf, Operation> OPERATION_CODEC =
			StreamCodec.of((buffer, operation) -> ByteBufCodecs.VAR_INT.encode(buffer, operation.wireId()),
					buffer -> Operation.fromWireId(ByteBufCodecs.VAR_INT.decode(buffer)));

	public static final StreamCodec<RegistryFriendlyByteBuf, TaskPresentationPayloadV1> CODEC =
			StreamCodec.composite(OPERATION_CODEC, TaskPresentationPayloadV1::operation,
					UUIDUtil.STREAM_CODEC, TaskPresentationPayloadV1::assignmentId,
					ByteBufCodecs.VAR_LONG, TaskPresentationPayloadV1::sequence,
					(Function3<TaskPresentationPayloadV1.Operation, UUID, Long, TaskPresentationPayloadV1>)
						TaskPresentationPayloadV1::new);

	public TaskPresentationPayloadV1 {
		Objects.requireNonNull(operation, "operation");
		Objects.requireNonNull(assignmentId, "assignmentId");
		if (sequence <= 0) throw new IllegalArgumentException("Connection-local sequence must be positive");
	}

	@Override
	public Type<TaskPresentationPayloadV1> type() {
		return TYPE;
	}

	public enum Operation {
		REVEAL(0),
		CANCEL(1);

		private final int wireId;

		Operation(int wireId) { this.wireId = wireId; }

		int wireId() { return wireId; }

		static Operation fromWireId(int wireId) {
			return switch (wireId) {
				case 0 -> REVEAL;
				case 1 -> CANCEL;
				default -> throw new IllegalArgumentException("Unknown task presentation operation " + wireId);
			};
		}
	}
}
