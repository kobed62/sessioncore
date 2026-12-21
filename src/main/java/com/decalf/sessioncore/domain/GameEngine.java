package com.decalf.sessioncore.domain;

import java.util.Objects;
import com.decalf.sessioncore.domain.task.TaskRules;

public final class GameEngine {
	private final SessionRules sessionRules;
	private final DuoRules duoRules;
	private final ClockRules clockRules;
	private final TimeRules timeRules;
	private final DeathRules deathRules;
	private final NoticeRules noticeRules;
	private final PartnerDeathRules partnerDeathRules = new PartnerDeathRules();
	private final TaskRules taskRules = new TaskRules();
	private final RoleAdminRules roleAdminRules = new RoleAdminRules();
	private final SessionResetRules sessionResetRules = new SessionResetRules();

	public GameEngine() {
		this(new SessionRules(), new DuoRules(), new ClockRules(), new TimeRules(), new DeathRules(), new NoticeRules());
	}

	GameEngine(SessionRules sessionRules, DuoRules duoRules, ClockRules clockRules, TimeRules timeRules,
			DeathRules deathRules, NoticeRules noticeRules) {
		this.sessionRules = Objects.requireNonNull(sessionRules, "sessionRules");
		this.duoRules = Objects.requireNonNull(duoRules, "duoRules");
		this.clockRules = Objects.requireNonNull(clockRules, "clockRules");
		this.timeRules = Objects.requireNonNull(timeRules, "timeRules");
		this.deathRules = Objects.requireNonNull(deathRules, "deathRules");
		this.noticeRules = Objects.requireNonNull(noticeRules, "noticeRules");
	}

	public Transition apply(GameState state, GameAction action, DecisionContext context) {
		Objects.requireNonNull(state, "state");
		Objects.requireNonNull(action, "action");
		Objects.requireNonNull(context, "context");

		return switch (action) {
			case GameAction.PairPlayers pair -> duoRules.pair(state, pair, context);
			case GameAction.StartSession ignored -> sessionRules.start(state, context.nextSessionSettings(), context.taskCatalog());
			case GameAction.PauseSession ignored -> sessionRules.pause(state);
			case GameAction.ResumeSession ignored -> sessionRules.resume(state);
			case GameAction.EndSession ignored -> sessionRules.end(state);
			case GameAction.AdvanceTick tick -> clockRules.advance(state, tick.onlinePlayers());
			case GameAction.AdjustTime adjust -> timeRules.adjust(state, adjust);
			case GameAction.UnpairPlayer unpair -> duoRules.unpair(state, unpair);
			case GameAction.PlayerDied death -> deathRules.playerDied(state, death);
			case GameAction.AcknowledgeNotices acknowledge -> noticeRules.acknowledge(state, acknowledge);
			case GameAction.ReconcilePartnerDeath reconcile -> partnerDeathRules.reconcile(state, reconcile);
			case GameAction.AssignTask assign -> taskRules.assignToDuo(state, assign, context.taskCatalog());
			case GameAction.RerollTask reroll -> taskRules.reroll(state, reroll, context.taskCatalog());
			case GameAction.SettleTask settle -> taskRules.settle(state, settle);
			case GameAction.BiomeObserved observed -> taskRules.observeBiome(state, observed);
			case GameAction.DistributeRoles distribute -> roleAdminRules.distribute(state, distribute);
			case GameAction.ClearRole ignored -> roleAdminRules.clear(state);
			case GameAction.AutoPairPlayers autoPair -> duoRules.pairAvailable(state, autoPair, context);
			case GameAction.ResetSessionCore ignored -> sessionResetRules.reset(state, context.nextSessionSettings());
		};
	}
}
