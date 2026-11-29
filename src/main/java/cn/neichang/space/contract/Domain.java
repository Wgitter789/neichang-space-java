package cn.neichang.space.contract;

import java.time.Duration;
import java.time.LocalDateTime;
import java.time.ZoneOffset;
import java.util.List;

final class Domain {
  enum Role {
    STUDENT,
    EQUIPMENT_ADMIN,
    ADMIN
  }

  enum Status {
    AVAILABLE,
    MAINTENANCE,
    RETIRED
  }

  enum State {
    PENDING,
    APPROVED,
    REJECTED,
    CANCELLED,
    BORROWED,
    RETURNED
  }

  record Actor(long id, Role role) {
    boolean manager() {
      return role != Role.STUDENT;
    }
  }

  record User(long id, String username, String passwordHash, Role role) {}

  record Equipment(
      long id,
      String name,
      String model,
      String category,
      Status status,
      int totalQuantity,
      String remark,
      LocalDateTime createdAt,
      LocalDateTime updatedAt) {
    EquipmentView view(long used) {
      return new EquipmentView(
          id,
          name,
          model,
          category,
          status,
          totalQuantity,
          totalQuantity - used,
          remark,
          iso(createdAt),
          iso(updatedAt));
    }
  }

  record EquipmentView(
      long id,
      String name,
      String model,
      String category,
      Status status,
      int totalQuantity,
      long availableQuantity,
      String remark,
      String createdAt,
      String updatedAt) {}

  record Borrow(
      long id,
      long equipmentId,
      String equipmentName,
      String equipmentModel,
      long userId,
      String username,
      int quantity,
      LocalDateTime startTime,
      LocalDateTime endTime,
      String purpose,
      State state,
      Long reviewerId,
      String reviewerName,
      LocalDateTime reviewTime,
      String rejectReason,
      LocalDateTime pickupTime,
      LocalDateTime returnTime,
      LocalDateTime createdAt,
      LocalDateTime updatedAt) {
    BorrowView view(LocalDateTime now) {
      var cutoff = state == State.BORROWED ? now : state == State.RETURNED ? returnTime : null;
      int days = overdueDays(endTime, cutoff);
      return new BorrowView(
          id,
          equipmentId,
          equipmentName,
          equipmentModel,
          userId,
          username,
          quantity,
          iso(startTime),
          iso(endTime),
          purpose,
          state,
          reviewerId,
          reviewerName,
          iso(reviewTime),
          rejectReason,
          iso(pickupTime),
          iso(returnTime),
          days > 0,
          days,
          iso(createdAt),
          iso(updatedAt));
    }
  }

  record BorrowView(
      long id,
      long equipmentId,
      String equipmentName,
      String equipmentModel,
      long userId,
      String username,
      int quantity,
      String startTime,
      String endTime,
      String purpose,
      State state,
      Long reviewerId,
      String reviewerName,
      String reviewTime,
      String rejectReason,
      String pickupTime,
      String returnTime,
      boolean overdue,
      int overdueDays,
      String createdAt,
      String updatedAt) {}

  record BorrowLock(long id, long userId, State state) {}

  record Idempotency(String fingerprint, String responseJson, LocalDateTime expiresAt) {}

  record Usage(long equipmentId, long used) {}

  record Page<T>(List<T> list, long total, int page, int size) {}

  record PageArgs(int page, int size) {
    long offset() {
      return (long) (page - 1) * size;
    }
  }

  record Window(LocalDateTime start, LocalDateTime end) {}

  record EquipmentQuery(String keyword, String category, Status status, PageArgs paging) {}

  record BorrowQuery(Long equipmentId, Long userId, State state, PageArgs paging) {}

  static String iso(LocalDateTime time) {
    return time == null ? null : time.toInstant(ZoneOffset.UTC).toString();
  }

  static int overdueDays(LocalDateTime end, LocalDateTime cutoff) {
    if (cutoff == null || !cutoff.isAfter(end)) return 0;
    return (int) (Duration.between(end, cutoff.minusNanos(1)).toDays() + 1);
  }
}
