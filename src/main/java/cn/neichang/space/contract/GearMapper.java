package cn.neichang.space.contract;

import static cn.neichang.space.contract.Domain.*;

import java.time.LocalDateTime;
import java.util.List;
import java.util.Map;
import org.apache.ibatis.annotations.*;

/**
 * 设备借用契约的专用 MyBatis 映射。
 * SQL 仅访问 contract_* 表；资源锁、申请锁、库存占用及幂等键各有明确的查询方法。
 */
@Mapper
interface GearMapper {
  String EQUIPMENT_FIELDS =
      "id, name, model, category, status, total_quantity, remark, created_at, updated_at";
  String ACTIVE = "state IN ('PENDING','APPROVED','BORROWED')";
  String EQUIPMENT_FILTER =
      """
      <where>
        <if test="keyword != null">AND (LOCATE(#{keyword}, name) &gt; 0 OR LOCATE(#{keyword}, model) &gt; 0)</if>
        <if test="category != null">AND category = #{category}</if>
        <if test="status != null">AND status = #{status}</if>
      </where>
      """;
  String BORROW_SELECT =
      """
      SELECT br.id, br.equipment_id, eq.name AS equipment_name, eq.model AS equipment_model,
             br.user_id, owner.username, br.quantity, br.start_time, br.end_time, br.purpose, br.state,
             br.reviewer_id, reviewer.username AS reviewer_name, br.review_time, br.reject_reason,
             br.pickup_time, br.return_time, br.created_at, br.updated_at
      FROM contract_borrow_requests br
      JOIN contract_equipments eq ON eq.id = br.equipment_id
      JOIN contract_users owner ON owner.id = br.user_id
      LEFT JOIN contract_users reviewer ON reviewer.id = br.reviewer_id
      """;
  String BORROW_FILTER =
      """
      <where>
        <if test="equipmentId != null">AND br.equipment_id = #{equipmentId}</if>
        <if test="userId != null">AND br.user_id = #{userId}</if>
        <if test="state != null">AND br.state = #{state}</if>
      </where>
      """;

  /**
   * 按用户名读取设备契约账号及密码摘要、角色。
   */
  @Select(
      "SELECT id, username, password_hash, role FROM contract_users WHERE username = #{username}")
  User user(String username);

  /**
   * 按关键词、分类和状态筛选并分页读取设备。
   */
  @Select(
      "<script>SELECT "
          + EQUIPMENT_FIELDS
          + " FROM contract_equipments "
          + EQUIPMENT_FILTER
          + " ORDER BY id LIMIT #{paging.size} OFFSET #{paging.offset}</script>")
  List<Equipment> equipments(EquipmentQuery query);

  /**
   * 使用与列表相同的筛选条件统计设备总数。
   */
  @Select("<script>SELECT COUNT(*) FROM contract_equipments " + EQUIPMENT_FILTER + "</script>")
  long equipmentCount(EquipmentQuery query);

  /**
   * 读取设备并持有排他行锁，供上层事务串行化库存相关变更。
   */
  @Select("SELECT " + EQUIPMENT_FIELDS + " FROM contract_equipments WHERE id = #{id} FOR UPDATE")
  Equipment lockEquipment(long id);

  /**
   * 新建设备并回填生成主键。
   */
  @Insert(
      """
      INSERT INTO contract_equipments (name, model, category, status, total_quantity, remark, created_at, updated_at)
      VALUES (#{name}, #{model}, #{category}, #{status}, #{totalQuantity}, #{remark}, #{createdAt}, #{updatedAt})
      """)
  @Options(useGeneratedKeys = true, keyProperty = "id")
  void addEquipment(Map<String, Object> values);

  /**
   * 按编号更新已校验的设备字段。
   */
  @Update(
      """
      UPDATE contract_equipments SET name=#{name}, model=#{model}, category=#{category}, status=#{status},
          total_quantity=#{totalQuantity}, remark=#{remark}, updated_at=#{updatedAt} WHERE id=#{id}
      """)
  void updateEquipment(Equipment equipment);

  /**
   * 统计待审核、已通过和已借出申请数，用于报废或减库存限制。
   */
  @Select("SELECT COUNT(*) FROM contract_borrow_requests WHERE equipment_id=#{id} AND " + ACTIVE)
  long activeCount(long id);

  /**
   * 汇总有效申请在指定时间范围的占用数量。
   * 有结束时间时按区间相交筛选；结束为空时按给定时点筛选，首尾相接的借用不重叠。
   */
  @Select(
      "<script>SELECT equipment_id, SUM(quantity) AS used FROM contract_borrow_requests WHERE "
          + ACTIVE
          + """
          AND equipment_id IN <foreach collection="ids" item="id" open="(" separator="," close=")">#{id}</foreach>
          AND end_time &gt; #{start}
          <choose>
            <when test="end != null">AND start_time &lt; #{end}</when>
            <otherwise>AND start_time &lt;= #{start}</otherwise>
          </choose>
          GROUP BY equipment_id</script>
          """)
  List<Usage> occupancy(
      @Param("ids") List<Long> ids,
      @Param("start") LocalDateTime start,
      @Param("end") LocalDateTime end);

  /**
   * 新建 PENDING 借用申请并回填主键。
   */
  @Insert(
      """
      INSERT INTO contract_borrow_requests (equipment_id, user_id, quantity, start_time, end_time, purpose, state, created_at, updated_at)
      VALUES (#{equipmentId}, #{userId}, #{quantity}, #{start}, #{end}, #{purpose}, 'PENDING', #{now}, #{now})
      """)
  @Options(useGeneratedKeys = true, keyProperty = "id")
  void addBorrow(Map<String, Object> values);

  /**
   * 联结设备、申请者及审核者信息，读取单条借用详情。
   */
  @Select(BORROW_SELECT + " WHERE br.id=#{id}")
  Borrow borrow(long id);

  /**
   * 按筛选条件分页读取借用详情，优先展示较新记录。
   */
  @Select(
      "<script>"
          + BORROW_SELECT
          + BORROW_FILTER
          + " ORDER BY br.created_at DESC, br.id DESC LIMIT #{paging.size} OFFSET"
          + " #{paging.offset}</script>")
  List<Borrow> borrows(BorrowQuery query);

  /**
   * 使用与申请列表相同的筛选条件统计总数。
   */
  @Select("<script>SELECT COUNT(*) FROM contract_borrow_requests br " + BORROW_FILTER + "</script>")
  long borrowCount(BorrowQuery query);

  /**
   * 读取申请所属设备编号，供服务按设备再申请的固定顺序加锁。
   */
  @Select("SELECT equipment_id FROM contract_borrow_requests WHERE id=#{id}")
  Long borrowEquipmentId(long id);

  /**
   * 锁定申请并读取状态与归属，供状态机检查使用。
   */
  @Select("SELECT id, user_id, state FROM contract_borrow_requests WHERE id=#{id} FOR UPDATE")
  BorrowLock lockBorrow(long id);

  /**
   * 更新申请状态及相应审核、领取或归还时间字段。
   * 允许的状态迁移已在服务层校验，此映射负责执行对应字段更新。
   */
  @Update(
      """
      <script>
      UPDATE contract_borrow_requests <set>
        state=#{state}, updated_at=#{now},
        <if test="reviewer != null">reviewer_id=#{reviewer}, review_time=#{now}, reject_reason=#{reason},</if>
        <if test="state.name() == 'BORROWED'">pickup_time=#{now},</if>
        <if test="state.name() == 'RETURNED'">return_time=#{now},</if>
      </set> WHERE id=#{id}
      </script>
      """)
  void setBorrowState(
      @Param("id") long id,
      @Param("state") State state,
      @Param("now") LocalDateTime now,
      @Param("reviewer") Long reviewer,
      @Param("reason") String reason);

  /**
   * 按用户与请求键插入占位记录，重复键时保持已有记录内容。
   */
  @Insert(
      """
      INSERT INTO contract_idempotency_records (user_id, request_key, fingerprint) VALUES (#{user}, #{key}, #{fingerprint})
      ON DUPLICATE KEY UPDATE request_key=request_key
      """)
  void ensureIdempotency(
      @Param("user") long user, @Param("key") byte[] key, @Param("fingerprint") String fingerprint);

  /**
   * 锁定请求键记录并读取指纹、响应 JSON 和有效期。
   */
  @Select(
      """
      SELECT fingerprint, CAST(response_json AS CHAR CHARACTER SET utf8mb4) AS response_json, expires_at
      FROM contract_idempotency_records WHERE user_id=#{user} AND request_key=#{key} FOR UPDATE
      """)
  Idempotency lockIdempotency(@Param("user") long user, @Param("key") byte[] key);

  /**
   * 保存成功创建的请求指纹、响应与过期时间。
   */
  @Update(
      """
      UPDATE contract_idempotency_records SET fingerprint=#{fingerprint}, response_json=#{data}, expires_at=#{expires}
      WHERE user_id=#{user} AND request_key=#{key}
      """)
  void saveIdempotency(
      @Param("user") long user,
      @Param("key") byte[] key,
      @Param("fingerprint") String fingerprint,
      @Param("data") String data,
      @Param("expires") LocalDateTime expires);
}
