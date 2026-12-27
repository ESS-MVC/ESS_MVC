package com.ess.modules.admin.repository;

import com.ess.modules.admin.entity.SystemBackup;
import org.springframework.data.jpa.repository.JpaRepository;

import java.util.List;

public interface SystemBackupRepository extends JpaRepository<SystemBackup, Long> {
    List<SystemBackup> findAllByOrderByCreatedAtDesc();

    boolean existsBySha256ChecksumIgnoreCase(String sha256Checksum);
}
