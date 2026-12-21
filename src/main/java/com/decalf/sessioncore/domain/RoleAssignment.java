package com.decalf.sessioncore.domain;

import java.util.Objects;
import java.util.Set;
import java.util.UUID;

/** One complete, private role distribution for a session. */
public record RoleAssignment(UUID id, int sessionNumber, UUID boogeymanId,
		Set<UUID> societyMemberIds, Set<UUID> participantIds, String societyCodeword) {
	public RoleAssignment {
		Objects.requireNonNull(id, "id");
		if (sessionNumber <= 0) throw new IllegalArgumentException("Role session number must be positive");
		societyMemberIds = Set.copyOf(Objects.requireNonNull(societyMemberIds, "societyMemberIds"));
		participantIds = Set.copyOf(Objects.requireNonNull(participantIds, "participantIds"));
		Objects.requireNonNull(societyCodeword, "societyCodeword");
		if (!societyMemberIds.isEmpty() && societyMemberIds.size() != 2) throw new IllegalArgumentException("Secret Society requires two members");
		if (boogeymanId != null && societyMemberIds.contains(boogeymanId)) throw new IllegalArgumentException("Boogeyman and Society roles must be held by different players");
		if ((boogeymanId != null && !participantIds.contains(boogeymanId)) || !participantIds.containsAll(societyMemberIds))
			throw new IllegalArgumentException("Every special role holder must be a participant");
		if (!societyMemberIds.isEmpty() && societyCodeword.isBlank()) throw new IllegalArgumentException("Secret Society codeword cannot be blank");
	}

	public Set<UUID> memberIds() {
		java.util.HashSet<UUID> result = new java.util.HashSet<>(societyMemberIds);
		if (boogeymanId != null) result.add(boogeymanId);
		return Set.copyOf(result);
	}

	public String roleFor(UUID playerId) {
		if (boogeymanId != null && boogeymanId.equals(playerId)) return "The Boogeyman";
		if (societyMemberIds.contains(playerId)) return "Part of the Secret Society";
		return "A normal player";
	}
}
