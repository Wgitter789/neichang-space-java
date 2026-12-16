package cn.neichang.space;
import org.springframework.context.event.EventListener;
import org.springframework.stereotype.Component;
/**
 * 借阅操作成功后的庄园同步事件。
 * 事件只携带借阅编号，监听器再查询所属用户，避免在事件对象中复制整份借阅数据。
 */
record IslandLoanChanged(long loanId) {}
/**
 * 借阅变化触发的庄园奖励同步监听器。
 * 同步失败只记录延后处理信息，由后续结算补算，避免奖励同步失败影响已经完成的借阅操作。
 */
@Component
class IslandActivityListener {
  final Store db;final IslandService islands;
  IslandActivityListener(Store db,IslandService islands){this.db=db;this.islands=islands;}
  // Controllers publish after the circulation transaction has returned successfully.
  /**
   * 根据借阅事件查询所属用户并同步成长奖励。
   * 异常只记录延后结算，后台轮询仍可按事实重新同步。
   */
  @EventListener
  public void changed(IslandLoanChanged event){try{var loan=db.one("SELECT user_id FROM library_loans WHERE id=?",event.loanId());if(loan!=null)islands.sync(Api.num(loan,"user_id"));}catch(Exception e){org.slf4j.LoggerFactory.getLogger(getClass()).warn("Island loan reward deferred to settlement");}}
}
