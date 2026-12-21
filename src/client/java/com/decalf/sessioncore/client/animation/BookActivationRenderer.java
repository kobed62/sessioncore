package com.decalf.sessioncore.client.animation;

import com.decalf.sessioncore.SessionCore;
import com.mojang.blaze3d.vertex.PoseStack;
import com.mojang.blaze3d.vertex.VertexConsumer;
import net.minecraft.client.renderer.SubmitNodeCollector;
import net.minecraft.client.renderer.rendertype.RenderTypes;
import net.minecraft.resources.Identifier;

/** Draws the two sided book in the pose already prepared by vanilla's totem activation renderer. */
public final class BookActivationRenderer {
	private static final Identifier FRONT = SessionCore.id("textures/gui/task_reveal_book.png");
	private static final Identifier BACK = SessionCore.id("textures/gui/task_reveal_book_back.png");
	private static final float HALF_WIDTH = 0.46f;
	private static final float HALF_HEIGHT = HALF_WIDTH * 1182.0f / 1330.0f;
	private static final float HALF_DEPTH = 0.025f;

	private BookActivationRenderer() { }

	public static void submit(PoseStack pose, SubmitNodeCollector collector) {
		boolean reverse = pose.last().pose().m22() < 0.0f;
		Identifier texture = reverse ? FRONT : BACK;
		collector.submitCustomGeometry(pose, RenderTypes.blockScreenEffect(texture),
				(stackPose, vertices) -> quad(stackPose, vertices, reverse));
	}

	private static void quad(PoseStack.Pose pose, VertexConsumer vertices, boolean reverse) {
		float left = -HALF_WIDTH;
		float right = HALF_WIDTH;
		float bottom = -HALF_HEIGHT;
		float top = HALF_HEIGHT;
		if (!reverse) {
			vertex(pose, vertices, left, bottom, HALF_DEPTH, 0, 1);
			vertex(pose, vertices, right, bottom, HALF_DEPTH, 1, 1);
			vertex(pose, vertices, right, top, HALF_DEPTH, 1, 0);
			vertex(pose, vertices, left, top, HALF_DEPTH, 0, 0);
		} else {
			vertex(pose, vertices, right, bottom, -HALF_DEPTH, 0, 1);
			vertex(pose, vertices, left, bottom, -HALF_DEPTH, 1, 1);
			vertex(pose, vertices, left, top, -HALF_DEPTH, 1, 0);
			vertex(pose, vertices, right, top, -HALF_DEPTH, 0, 0);
		}
	}

	private static void vertex(PoseStack.Pose pose, VertexConsumer vertices, float x, float y, float z,
			float u, float v) {
		vertices.addVertex(pose, x, y, z).setColor(0xFFFFFFFF).setUv(u, v);
	}
}
