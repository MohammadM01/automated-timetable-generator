package io.github.mohammadm01.ismtimetables.schoolconfig.persistence;

import java.util.UUID;
import org.springframework.data.jpa.repository.JpaRepository;

interface SchoolSettingsRepository extends JpaRepository<SchoolSettingsEntity, UUID> {
}
