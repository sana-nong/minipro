package com.sit.govopp.repository;

import com.sit.govopp.entity.NotificationAlert;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.stereotype.Repository;

import java.util.List;
import java.util.Optional;

@Repository
public interface NotificationAlertRepository extends JpaRepository<NotificationAlert, Long> {
    List<NotificationAlert> findByUserIdentifierOrderByCreatedAtDesc(String userIdentifier);
    Optional<NotificationAlert> findByUniqueAlertKey(String uniqueAlertKey);
    long countByUserIdentifierAndIsReadFalse(String userIdentifier);
}
