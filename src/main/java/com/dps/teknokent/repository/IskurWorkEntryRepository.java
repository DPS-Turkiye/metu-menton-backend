package com.dps.teknokent.repository;

import java.time.LocalDate;
import java.util.Collection;
import java.util.List;
import java.util.UUID;

import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Modifying;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.query.Param;

import com.dps.teknokent.domain.IskurWeekStatus;
import com.dps.teknokent.domain.IskurWorkEntryKind;
import com.dps.teknokent.entity.IskurWorkEntry;

public interface IskurWorkEntryRepository extends JpaRepository<IskurWorkEntry, UUID> {

	List<IskurWorkEntry> findByWeekIdOrderByEntryDateAscSortOrderAsc(UUID weekId);

	List<IskurWorkEntry> findByWeekIdIn(Collection<UUID> weekIds);

	/**
	 * The task goes to someone else: the lines that used it keep their own title and minutes, as when it is deleted.
	 */
	@Modifying(flushAutomatically = true)
	@Query("update IskurWorkEntry entry set entry.taskId = null where entry.taskId = :taskId")
	void detachTask(@Param("taskId") UUID taskId);

	/** Each intern's latest saved weekly-log line (saving a day writes its lines anew). */
	@Query("select new com.dps.teknokent.repository.UserMoment(w.userId, max(e.createdAt)) from IskurWorkEntry e, IskurWorkWeek w "
			+ "where w.id = e.weekId and w.userId in :userIds group by w.userId")
	List<UserMoment> lastEntryOf(@Param("userIds") Collection<UUID> userIds);

	/**
	 * Minutes of one kind worked from {@code first} to {@code last}, in the program's logs of these statuses and on its
	 * approved days: a "daily" week is never sent, and only its days are approved, so no line counts twice.
	 */
	@Query("""
			select coalesce(sum(entry.minutes), 0) from IskurWorkEntry entry, IskurWorkWeek week
			where week.id = entry.weekId and week.programId = :programId and (week.status in :statuses
			or exists (select day.id from IskurWorkDay day where day.weekId = week.id
			and day.workDate = entry.entryDate and day.status = com.dps.teknokent.domain.IskurWeekStatus.APPROVED))
			and entry.kind = :kind and entry.entryDate between :first and :last""")
	long sumMinutes(@Param("programId") UUID programId, @Param("kind") IskurWorkEntryKind kind,
			@Param("statuses") Collection<IskurWeekStatus> statuses, @Param("first") LocalDate first,
			@Param("last") LocalDate last);
}
