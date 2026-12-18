package com.pharma.medicinestock.repository;
import com.pharma.medicinestock.entity.AuditLog;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.query.Param;
import java.time.LocalDateTime;
import java.util.List;

public interface AuditLogRepository extends JpaRepository<AuditLog, Long> {

    void deleteByAffectedUserId(Long userId);

    @org.springframework.data.jpa.repository.Modifying
    @Query("UPDATE AuditLog a SET a.performedBy = null WHERE a.performedBy.id = :userId")
    void nullifyPerformedBy(@Param("userId") Long userId);

    @Query("SELECT a FROM AuditLog a " +
           "JOIN FETCH a.affectedUser u JOIN FETCH a.medicine m " +
           "LEFT JOIN FETCH a.performedBy " +
           "WHERE a.performedAt >= :start AND a.performedAt < :end " +
           "ORDER BY a.performedAt DESC")
    List<AuditLog> findWithDetailsBetween(
            @Param("start") LocalDateTime start,
            @Param("end") LocalDateTime end);
}
