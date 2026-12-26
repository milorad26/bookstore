package com.bookstore.repository;

import com.bookstore.model.GiftCard;
import com.bookstore.model.GiftCardStatus;
import jakarta.persistence.LockModeType;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Lock;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.query.Param;
import org.springframework.data.domain.Pageable;
import org.springframework.transaction.annotation.Transactional;

import java.util.List;
import java.util.Optional;

public interface GiftCardRepository extends JpaRepository<GiftCard, Long> {

    @Lock(LockModeType.PESSIMISTIC_WRITE)
    @Query("select g from GiftCard g where g.codeHash = :codeHash")
    Optional<GiftCard> findByCodeHashForUpdate(@Param("codeHash") String codeHash);

    Optional<GiftCard> findByCodeHash(String codeHash);

    @Lock(LockModeType.PESSIMISTIC_WRITE)
    @Query("select g from GiftCard g where g.id = :id")
    Optional<GiftCard> findByIdForUpdate(@Param("id") Long id);

    @Lock(LockModeType.PESSIMISTIC_WRITE)
    @Transactional
    List<GiftCard> findByStatusInAndDeliveryEmailSentFalse(List<GiftCardStatus> statuses, Pageable pageable);
}
