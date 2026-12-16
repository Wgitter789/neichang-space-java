package cn.neichang.space.contract;

import java.time.Duration;
import java.time.LocalDateTime;
import java.time.ZoneOffset;
import java.util.List;

/**
 * 设备借用契约的领域枚举、记录与响应视图。
 * 设备状态与申请状态分开表示；响应转换集中处理 UTC 时间、可用数量和逾期天数。
 */
final class Domain {
  /**
   * 设备契约账号角色：学生、设备管理员与系统管理员。
   */
  enum Role {
    STUDENT,
    EQUIPMENT_ADMIN,
    ADMIN
  }

  /**
   * 设备本身的可用、维护或报废状态，与借用申请状态独立。
   */
  enum Status {
    AVAILABLE,
    MAINTENANCE,
    RETIRED
  }

  /**
   * 设备借用申请状态，表示待审核、通过、驳回、取消、借出与归还。
   */
  enum State {
    PENDING,
    APPROVED,
    REJECTED,
    CANCELLED,
    BORROWED,
    RETURNED
  }

  /**
   * 设备域操作身份，仅携带用户编号与角色。
   */
  record Actor(long id, Role role) {
    /**
     * 设备管理员和系统管理员均可管理设备，学生角色不可管理。
     */
    boolean manager() {
      return role != Role.STUDENT;
    }
  }

  /**
   * 设备契约账号的数据库读取模型，包含认证所需的密码摘要。
   */
  record User(long id, String username, String passwordHash, Role role) {}

  /**
   * 设备数据库记录，保存库存总量及维护字段。
   */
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
    /**
     * 根据已占用数量计算剩余数量，并转换创建及更新时间。
     */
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

  /**
   * 设备对外视图，附加给定时间范围内的可借数量。
   */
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

  /**
   * 借用申请及其关联设备、申请者和审核信息的读取模型。
   */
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
    /**
     * 将借用记录转换为响应视图并计算逾期。
     * 在借时以当前时间为截止，已归还时以归还时间为截止，其余状态不计算逾期。
     */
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

  /**
   * 借用申请对外视图，使用格式化时间并附加逾期标记与天数。
   */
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

  /**
   * 状态变更时读取的最小申请锁记录，包含编号、归属与当前状态。
   */
  record BorrowLock(long id, long userId, State state) {}

  /**
   * 设备契约的请求指纹、已保存响应和到期时间。
   */
  record Idempotency(String fingerprint, String responseJson, LocalDateTime expiresAt) {}

  /**
   * 单种设备在给定时间条件下的占用数量。
   */
  record Usage(long equipmentId, long used) {}

  /**
   * 分页相关的数据记录，集中携带页码、每页数量或列表结果。
   */
  record Page<T>(List<T> list, long total, int page, int size) {}

  /**
   * 经过规范化的分页页码与每页数量。
   */
  record PageArgs(int page, int size) {
    /**
     * 将从一开始的页码换算为 SQL 偏移量，使用 long 参与乘法。
     */
    long offset() {
      return (long) (page - 1) * size;
    }
  }

  /**
   * 借用或查询的 UTC 时间窗口；结束为空时表示查询指定时点。
   */
  record Window(LocalDateTime start, LocalDateTime end) {}

  /**
   * 设备筛选条件及分页参数。
   */
  record EquipmentQuery(String keyword, String category, Status status, PageArgs paging) {}

  /**
   * 设备借用申请筛选条件及分页参数。
   */
  record BorrowQuery(Long equipmentId, Long userId, State state, PageArgs paging) {}

  /**
   * 把 UTC 语义的 LocalDateTime 转为 ISO-8601 时间字符串，空值保持为空。
   */
  static String iso(LocalDateTime time) {
    return time == null ? null : time.toInstant(ZoneOffset.UTC).toString();
  }

  /**
   * 计算超过应还时间的天数，不足一天按一天计。
   * 先减一纳秒再向上取整，确保刚好逾期一个整天时不多计一天。
   */
  static int overdueDays(LocalDateTime end, LocalDateTime cutoff) {
    if (cutoff == null || !cutoff.isAfter(end)) return 0;
    return (int) (Duration.between(end, cutoff.minusNanos(1)).toDays() + 1);
  }
}
