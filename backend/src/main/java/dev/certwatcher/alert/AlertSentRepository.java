package dev.certwatcher.alert;

import org.springframework.data.jpa.repository.JpaRepository;

public interface AlertSentRepository extends JpaRepository<AlertSent, Long> {
}
