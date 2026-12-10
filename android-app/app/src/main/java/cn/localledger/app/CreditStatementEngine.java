package cn.localledger.app;

import java.math.BigDecimal;
import java.time.Instant;
import java.time.LocalDate;
import java.time.ZoneId;
import java.util.*;

/** Pure account-side ledger under an explicitly selected allocation policy, not bank data. */
public final class CreditStatementEngine {
  public static final String OPENING_BILLED="opening:billed", OPENING_UNBILLED="opening:unbilled";
  private static final BigDecimal ZERO=new BigDecimal("0.00"), MAX=new BigDecimal("9999999999999.99");
  private CreditStatementEngine() {}
  public enum Kind { CHARGE, CREDIT, EXPENSE_REFUND, INCOME_REFUND, STATEMENT_REFINANCE }
  public static final class Opening {
    public final Instant anchor;public final BigDecimal billedUnpaid,unbilled,overpayment;
    public Opening(Instant anchor,BigDecimal billedUnpaid,BigDecimal unbilled,BigDecimal overpayment){this.anchor=Objects.requireNonNull(anchor,"anchor");this.billedUnpaid=money(billedUnpaid,false);this.unbilled=money(unbilled,false);this.overpayment=money(overpayment,false);if(anchor.toEpochMilli()<=0)throw bad("期初时间无效");}
  }
  public static final class Policy {
    public final int billingDay,repayValue;public final boolean statementDayInCurrentCycle;public final String repayMode;public final ZoneId zone;
    public Policy(int day,boolean sameDay,String mode,int repayValue,ZoneId zone){this.billingDay=day;this.statementDayInCurrentCycle=sameDay;this.repayMode=mode;this.repayValue=repayValue;this.zone=Objects.requireNonNull(zone,"zone");CreditCycleDates.forDate(LocalDate.of(2024,1,15),day,sameDay,mode,repayValue,zone);}
    CreditCycleDates.Cycle cycle(Instant at){return CreditCycleDates.forDate(at,billingDay,statementDayInCurrentCycle,repayMode,repayValue,zone);}
  }
  public static final class Event {
    public final String id,reference;public final Instant at;public final Kind kind;public final BigDecimal amount;
    public Event(String id,Instant at,Kind kind,BigDecimal amount,String reference){if(id==null||id.trim().isEmpty()||id.length()>200||id.startsWith("opening:"))throw bad("事件标识无效");this.id=id;this.at=Objects.requireNonNull(at,"at");this.kind=Objects.requireNonNull(kind,"kind");this.amount=money(amount,true);this.reference=reference==null?"":reference;}
  }
  public static final class Bucket {
    public final String id;public final LocalDate statementDate,repaymentDate;public final BigDecimal issued,remaining;public final boolean closed,grossKnown;
    private Bucket(State s){id=s.id;statementDate=s.cycle==null?null:s.cycle.statementDate;repaymentDate=s.cycle==null?null:s.cycle.repaymentDate;issued=s.grossKnown?s.gross:null;remaining=s.remaining;closed=s.closed;grossKnown=s.grossKnown;}
  }
  public static final class Result {
    public final List<Bucket> buckets;public final BigDecimal overpayment,expectedBalance,debtTotal;public final boolean balanceReconcilable=true;
    private Result(Collection<State> states,BigDecimal pool,BigDecimal balance){List<Bucket> result=new ArrayList<>();BigDecimal debt=ZERO;for(State s:states){result.add(new Bucket(s));debt=debt.add(s.remaining);}buckets=Collections.unmodifiableList(result);overpayment=pool;expectedBalance=balance;debtTotal=debt;}
  }
  private static final class State {
    final String id;final CreditCycleDates.Cycle cycle;final boolean grossKnown;BigDecimal gross,remaining;boolean closed;long revision;
    State(String id,CreditCycleDates.Cycle cycle,boolean known,BigDecimal gross,BigDecimal remaining,boolean closed){this.id=id;this.cycle=cycle;this.grossKnown=known;this.gross=gross;this.remaining=remaining;this.closed=closed;}
  }
  private static final class Origin {final State bucket;final BigDecimal amount;BigDecimal refunded=ZERO;Origin(State b,BigDecimal amount){bucket=b;this.amount=amount;}}
  private static final class Allocation {final State bucket;BigDecimal amount;long revision;Allocation(State b,BigDecimal amount,long revision){bucket=b;this.amount=amount;this.revision=revision;}}
  private static final class Credit {final BigDecimal amount;BigDecimal refunded=ZERO;final List<Allocation> allocations=new ArrayList<>();Credit(BigDecimal amount){this.amount=amount;}}
  private static final class Engine {
    final Policy policy;final LinkedHashMap<String,State> states=new LinkedHashMap<>();final Map<String,Origin> origins=new HashMap<>();final Map<String,Credit> credits=new HashMap<>();BigDecimal pool,expected;long poolRevision;
    Engine(Opening opening,Policy policy){this.policy=policy;pool=opening.overpayment;expected=money(pool.subtract(opening.billedUnpaid).subtract(opening.unbilled),false,true);State billed=new State(OPENING_BILLED,null,false,ZERO,opening.billedUnpaid,true);states.put(billed.id,billed);CreditCycleDates.Cycle current=policy.cycle(opening.anchor);State unbilled=new State(key(current),current,false,opening.unbilled,opening.unbilled,false);states.put(unbilled.id,unbilled);origins.put(OPENING_BILLED,new Origin(billed,opening.billedUnpaid));origins.put(OPENING_UNBILLED,new Origin(unbilled,opening.unbilled));applyPool();verify();}
    State bucket(Instant at){CreditCycleDates.Cycle cycle=policy.cycle(at);String id=key(cycle);State result=states.get(id);if(result==null){result=new State(id,cycle,true,ZERO,ZERO,false);states.put(id,result);}return result;}
    List<State> ordered(){List<State> ordered=new ArrayList<>(states.values());ordered.sort((a,b)->{if(a.cycle==null)return b.cycle==null?0:-1;if(b.cycle==null)return 1;return a.cycle.endExclusive.compareTo(b.cycle.endExclusive);});return ordered;}
    void close(Instant at){for(State state:states.values())if(state.cycle!=null&&!at.isBefore(Instant.ofEpochMilli(state.cycle.endMillis())))state.closed=true;}
    void applyPool(){for(State state:ordered()){if(pool.signum()==0)break;BigDecimal applied=pool.min(state.remaining);if(applied.signum()>0){state.remaining=state.remaining.subtract(applied);state.revision++;pool=pool.subtract(applied);poolRevision++;}}}
    void charge(Event event){State state=bucket(event.at);if(state.closed)throw bad("不能向已关闭账期新增消费");state.gross=money(state.gross.add(event.amount),false);state.remaining=money(state.remaining.add(event.amount),false);state.revision++;origins.put(event.id,new Origin(state,event.amount));applyPool();expected=money(expected.subtract(event.amount),false,true);}
    void credit(Event event){Credit credit=new Credit(event.amount);BigDecimal left=event.amount;for(State state:ordered()){if(left.signum()==0)break;BigDecimal applied=left.min(state.remaining);if(applied.signum()>0){state.remaining=state.remaining.subtract(applied);state.revision++;credit.allocations.add(new Allocation(state,applied,state.revision));left=left.subtract(applied);}}if(left.signum()>0){pool=money(pool.add(left),false);poolRevision++;credit.allocations.add(new Allocation(null,left,poolRevision));}credits.put(event.id,credit);expected=money(expected.add(event.amount),false,true);}
    /** Debt rescheduling offsets one chosen closed statement; it is neither income nor repayment. */
    void refinance(Event event){State state=states.get(event.reference);if(state==null)throw bad("账单分期引用的账期不存在");if(!state.closed)throw bad("只有已出账的账期可以申请账单分期");if(event.amount.compareTo(state.remaining)>0)throw bad("账单分期金额超过该期剩余欠款");state.remaining=state.remaining.subtract(event.amount);state.revision++;expected=money(expected.add(event.amount),false,true);}
    void expenseRefund(Event event){Origin origin=origins.get(event.reference);if(origin==null)throw bad("退款原消费缺失或未明确期初归属");if(origin.refunded.add(event.amount).compareTo(origin.amount)>0)throw bad("退款超过原消费剩余额度");State state=origin.bucket;if(!state.closed){if(state.gross.compareTo(event.amount)<0)throw bad("期初净额不足以证明可退款本金");state.gross=state.gross.subtract(event.amount);}BigDecimal paid=event.amount.min(state.remaining);state.remaining=state.remaining.subtract(paid);state.revision++;BigDecimal excess=event.amount.subtract(paid);if(excess.signum()>0){pool=money(pool.add(excess),false);poolRevision++;applyPool();}origin.refunded=origin.refunded.add(event.amount);expected=money(expected.add(event.amount),false,true);}
    void incomeRefund(Event event){Credit credit=credits.get(event.reference);if(credit==null)throw bad("收入退款缺少可追踪的原收入");if(credit.refunded.add(event.amount).compareTo(credit.amount)>0)throw bad("退款超过原收入剩余额度");BigDecimal left=event.amount;List<Allocation> selected=new ArrayList<>();for(int i=credit.allocations.size()-1;i>=0&&left.signum()>0;i--){Allocation a=credit.allocations.get(i);if(a.amount.signum()==0)continue;long current=a.bucket==null?poolRevision:a.bucket.revision;if(current!=a.revision)throw bad("原收入分配已受后续交易影响，需人工复核");selected.add(a);left=left.subtract(left.min(a.amount));}if(left.signum()!=0)throw bad("收入分配记录不完整");left=event.amount;for(Allocation a:selected){BigDecimal undo=left.min(a.amount);if(a.bucket==null){if(pool.compareTo(undo)<0)throw bad("原收入溢缴已被使用");pool=pool.subtract(undo);poolRevision++;a.revision=poolRevision;}else{a.bucket.remaining=money(a.bucket.remaining.add(undo),false);a.bucket.revision++;a.revision=a.bucket.revision;}a.amount=a.amount.subtract(undo);left=left.subtract(undo);}credit.refunded=credit.refunded.add(event.amount);expected=money(expected.subtract(event.amount),false,true);applyPool();}
    void verify(){BigDecimal debt=ZERO;for(State state:states.values()){money(state.remaining,false);money(state.gross,false);debt=money(debt.add(state.remaining),false);}if(pool.subtract(debt).compareTo(expected)!=0)throw new IllegalStateException("信用余额守恒检查失败");}
  }
  public static Result evaluate(Opening opening,Policy policy,List<Event> input,Instant asOf){Objects.requireNonNull(opening,"opening");Objects.requireNonNull(policy,"policy");Objects.requireNonNull(input,"events");Objects.requireNonNull(asOf,"asOf");if(asOf.isBefore(opening.anchor))throw bad("核对时刻早于期初");List<Event> events=new ArrayList<>(input);events.sort(Comparator.comparing((Event e)->e.at).thenComparing(e->e.id));Set<String> ids=new HashSet<>();for(Event event:events){if(!ids.add(event.id))throw bad("事件标识重复");if(!event.at.isAfter(opening.anchor)||event.at.isAfter(asOf))throw bad("交易须位于期初之后及核对时刻之前");if((event.kind==Kind.CHARGE||event.kind==Kind.CREDIT)&&!event.reference.isEmpty())throw bad("普通消费或收入不能携带退款关联");if((event.kind==Kind.EXPENSE_REFUND||event.kind==Kind.INCOME_REFUND)&&event.reference.isEmpty())throw bad("退款缺少原单关联");if(event.kind==Kind.STATEMENT_REFINANCE&&event.reference.isEmpty())throw bad("账单分期缺少指定的已出账账期");}
    events=dependencyOrder(events);Engine engine=new Engine(opening,policy);for(Event event:events){engine.close(event.at);switch(event.kind){case CHARGE:engine.charge(event);break;case CREDIT:engine.credit(event);break;case EXPENSE_REFUND:engine.expenseRefund(event);break;case INCOME_REFUND:engine.incomeRefund(event);break;case STATEMENT_REFINANCE:engine.refinance(event);break;default:throw bad("未知信用事件");}engine.verify();}engine.close(asOf);return new Result(engine.ordered(),engine.pool,engine.expected);}
  /** At a shared timestamp, debt rescheduling precedes charges; refund parents still precede children. */
  private static List<Event> dependencyOrder(List<Event> sorted){List<Event> result=new ArrayList<>();for(int start=0;start<sorted.size();){int end=start+1;while(end<sorted.size()&&sorted.get(end).at.equals(sorted.get(start).at))end++;Map<String,Event> group=new HashMap<>();for(int i=start;i<end;i++)group.put(sorted.get(i).id,sorted.get(i));Map<String,Integer> degrees=new HashMap<>();Map<String,List<Event>> children=new HashMap<>();PriorityQueue<Event> ready=new PriorityQueue<>(Comparator.comparingInt((Event e)->e.kind==Kind.STATEMENT_REFINANCE?0:1).thenComparing(e->e.id));for(int i=start;i<end;i++){Event event=sorted.get(i);boolean dependency=(event.kind==Kind.EXPENSE_REFUND||event.kind==Kind.INCOME_REFUND)&&!event.reference.isEmpty()&&group.containsKey(event.reference);degrees.put(event.id,dependency?1:0);if(dependency)children.computeIfAbsent(event.reference,k->new ArrayList<>()).add(event);else ready.add(event);}int written=0;while(!ready.isEmpty()){Event event=ready.remove();result.add(event);written++;for(Event child:children.getOrDefault(event.id,Collections.emptyList())){int remaining=degrees.get(child.id)-1;degrees.put(child.id,remaining);if(remaining==0)ready.add(child);}}if(written!=end-start)throw bad("同一时间的退款关联存在循环");start=end;}return result;}
  private static String key(CreditCycleDates.Cycle cycle){return "statement:"+cycle.statementDate;}
  private static BigDecimal money(BigDecimal value,boolean positive){return money(value,positive,false);}
  private static BigDecimal money(BigDecimal value,boolean positive,boolean signed){if(value==null||value.scale()>2||value.abs().compareTo(MAX)>0||(!signed&&value.signum()<0)||(positive&&value.signum()<=0))throw bad("信用金额无效、超过范围或超过两位小数");return value.setScale(2);}
  private static IllegalArgumentException bad(String message){return new IllegalArgumentException(message);}
}
