package cn.localledger.app;
import java.time.LocalDate;
final class CreditReminderDates {
 private CreditReminderDates(){}
 static String stage(LocalDate due,LocalDate today,int lead){if(lead!=0&&lead!=3&&lead!=7)throw new IllegalArgumentException("提前天数无效");if(due==null||today==null)return null;if(today.equals(due))return "due";return lead>0&&today.equals(due.minusDays(lead))?"before:"+lead:null;}
}
