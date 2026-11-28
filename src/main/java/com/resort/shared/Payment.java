package com.resort.shared;

/**
 * Q6 的 Payment 类。字段、构造方法、isProcessed()、getAmount() 与 assignment sheet 逐字一致，
 * 只填了 processPayment() 的方法体（作业要求 "keep the other part of source code unchanged"）。
 * 小组决定只支持 Alipay（DS §4.2、RS FR-03），所以 "Wechat" 也会被拒绝；字段注释是作业原文，未改。
 *
 * 和数据库的关系：本类是付款前的校验对象；payment 表的 is_processed 列仍由
 * BookingService.confirmPayment() / MemberService 在本方法返回 true 之后写入。
 * 会员费没有订单，约定 bookingID = 0，见 AmountDue。
 */
public class Payment {
  private int paymentID;
  private int bookingID;
  private double amount;
  private String paymentMethod; // Example: "Alipay", "Wechat"
  private boolean isProcessed;

    public Payment(int paymentID, int bookingID, double amount, String paymentMethod) {
      this.paymentID = paymentID;
      this.bookingID = bookingID;
      this.amount = amount;
      this.paymentMethod = paymentMethod;
      this.isProcessed = false;
    }

    public boolean processPayment() throws IllegalArgumentException {
      // Q6.1 - Fill in the Code
      if (!"Alipay".equals(paymentMethod)) {
        throw new IllegalArgumentException("Payment method must be \"Alipay\"");
      }
      double priceToPay = AmountDue.of(bookingID);
      if (Math.abs(amount - priceToPay) > 0.001) {
        throw new IllegalArgumentException("Payment amount " + amount + " does not match the price to be paid " + priceToPay);
      }
      isProcessed = true;
      return true;
    }

    public boolean isProcessed() {
      return isProcessed;
    }

    public double getAmount() {
      return amount;
    }
}
