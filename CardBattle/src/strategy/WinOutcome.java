package strategy;

/** 拼點勝利時對敗方造成的結果：HIT = 造成傷害、BLOCK = 擋下（無傷害）、DODGE = 閃避（播出攻擊動畫但 0 傷害）。 */
public enum WinOutcome { HIT, BLOCK, DODGE }
