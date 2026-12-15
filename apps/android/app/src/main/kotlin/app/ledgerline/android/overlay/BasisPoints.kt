package app.ledgerline.android.overlay

import java.math.BigInteger

private val TenThousand = BigInteger.valueOf(10_000)
private val Half = BigInteger.valueOf(5_000)

/** The bonus a rate of [bps] basis points makes of [received] (the smallest units), rounded half up; whole integers, as the web's `bonusFromBps`. */
fun bonusFromBps(received: Long, bps: Long): Long =
    (BigInteger.valueOf(received) * BigInteger.valueOf(bps) + Half).divide(TenThousand).toLong()

/** The fee a percentage of [bps] basis points makes of [sent] (the smallest units), rounded half away from zero; whole integers, as the web's `feeFromBps`. */
fun feeFromBps(sent: Long, bps: Long): Long {
    val fee = ((BigInteger.valueOf(sent).abs() * BigInteger.valueOf(bps) + Half).divide(TenThousand)).toLong()
    return if (sent < 0) -fee else fee
}
