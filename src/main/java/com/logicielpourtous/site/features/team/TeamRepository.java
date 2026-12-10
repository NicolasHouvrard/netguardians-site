package com.logicielpourtous.site.features.team;

import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Query;

import java.util.List;

public interface TeamRepository extends JpaRepository<Team, Long> {
    @Query("SELECT DISTINCT t FROM Team t LEFT JOIN FETCH t.members ORDER BY t.name")
    List<Team> findAllWithMembers();
}
