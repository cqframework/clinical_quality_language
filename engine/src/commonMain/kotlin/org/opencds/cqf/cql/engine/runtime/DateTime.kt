package org.opencds.cqf.cql.engine.runtime

import kotlin.js.JsExport
import kotlin.js.JsName
import kotlin.jvm.JvmOverloads
import kotlin.math.abs
import org.cqframework.cql.shared.BigDecimal
import org.cqframework.cql.shared.JsOnlyExport
import org.cqframework.cql.shared.ONE
import org.opencds.cqf.cql.engine.exception.CqlException
import org.opencds.cqf.cql.engine.exception.InvalidDateTime
import org.opencds.cqf.cql.engine.util.Date
import org.opencds.cqf.cql.engine.util.OffsetDateTime
import org.opencds.cqf.cql.engine.util.ZoneOffset
import org.opencds.cqf.cql.engine.util.dateFrom
import org.opencds.cqf.cql.engine.util.dateTimeFormatterIsoOffsetDateTimeFormat
import org.opencds.cqf.cql.engine.util.offsetDateTimeParse
import org.opencds.cqf.cql.engine.util.toPaddedString
import org.opencds.cqf.cql.engine.util.zoneOffsetOfHoursMinutes

@JsOnlyExport
@Suppress("NON_EXPORTABLE_TYPE")
class DateTime
@JvmOverloads
constructor(
    val dateTime: OffsetDateTime,
    override val precision: Precision = Precision.MILLISECOND,
) : BaseTemporal {
    override val type = dateTimeTypeName

    @JsExport.Ignore
    val zoneOffset: ZoneOffset
        get() = dateTime.getOffset()

    init {
        if (dateTime.getYear() < Constants.MIN_YEAR) {
            throw InvalidDateTime(
                "The year: ${dateTime.getYear()} falls below the accepted bounds of 0001-9999."
            )
        }

        if (dateTime.getYear() > Constants.MAX_YEAR) {
            throw InvalidDateTime(
                "The year: ${dateTime.getYear()} falls above the accepted bounds of 0001-9999."
            )
        }
    }

    @JsExport.Ignore
    override fun withPrecision(precision: Precision): DateTime {
        return DateTime(dateTime, precision)
    }

    private class DateTimeArgs(val dateTime: OffsetDateTime, val precision: Precision)

    private constructor(
        dateTimeArgs: DateTimeArgs
    ) : this(dateTimeArgs.dateTime, dateTimeArgs.precision)

    @JsExport.Ignore
    constructor(
        dateString: kotlin.String,
        offset: ZoneOffset?,
    ) : this(
        kotlin.run {
            if (offset == null) {
                throw CqlException("Cannot pass a null offset")
            }

            var dateString = dateString

            // Handles case when Tz is not complete (T02:04:59.123+01)
            if (
                dateString.matches("T[0-2]\\d:[0-5]\\d:[0-5]\\d\\.\\d{3}(\\+|-)\\d{2}$".toRegex())
            ) {
                dateString += ":00"
            }
            var size = 0
            val precision: Precision
            if (dateString.contains("T")) {
                val datetimeSplit = dateString.split("T")
                size += datetimeSplit[0].split("-").size
                val tzSplit =
                    if (dateString.contains("Z")) dateString.split("Z")
                    else datetimeSplit[1].split("[+-]".toRegex())
                size += tzSplit[0].split(":").size
                if (tzSplit[0].contains(".")) {
                    ++size
                }
                precision = Precision.fromDateTimeIndex(size - 1)
                if (tzSplit.size == 1 && !dateString.contains("Z")) {
                    dateString = TemporalHelper.autoCompleteDateTimeString(dateString, precision)
                    dateString += offset.getId()
                }
            } else {
                size += dateString.split("-").size
                precision = Precision.fromDateTimeIndex(size - 1)
                dateString = TemporalHelper.autoCompleteDateTimeString(dateString, precision)
                dateString += offset.getId()
            }

            val dateTime = offsetDateTimeParse(dateString)

            DateTimeArgs(dateTime, precision)
        }
    )

    @JsName("fromDateElements")
    constructor(
        offset: BigDecimal?,
        vararg dateElements: Int,
    ) : this(
        kotlin.run {
            if (offset == null) {
                throw CqlException("BigDecimal offset must be non-null")
            }

            if (dateElements.isEmpty()) {
                throw InvalidDateTime("DateTime must include a year")
            }

            val zoneOffset = toZoneOffset(offset)

            var dateString = StringBuilder()
            val stringElements = TemporalHelper.normalizeDateTimeElements(*dateElements)

            for (i in stringElements.indices) {
                if (i == 0) {
                    dateString.append(stringElements[i])
                    continue
                } else if (i < 3) {
                    dateString.append("-")
                } else if (i == 3) {
                    dateString.append("T")
                } else if (i < 6) {
                    dateString.append(":")
                } else if (i == 6) {
                    dateString.append(".")
                }
                dateString.append(stringElements[i])
            }

            val precision = Precision.fromDateTimeIndex(stringElements.size - 1)
            dateString =
                StringBuilder()
                    .append(
                        TemporalHelper.autoCompleteDateTimeString(dateString.toString(), precision)
                    )
            dateString.append(zoneOffset.getId())
            val dateTime = offsetDateTimeParse(dateString.toString())

            DateTimeArgs(dateTime, precision)
        }
    )

    @JsExport.Ignore
    fun expandPartialMinFromPrecision(precision: Precision): DateTime {
        var odt = this.dateTime.plusYears(0)
        for (i in precision.toDateTimeIndex() + 1..6) {
            odt =
                odt.with(
                    Precision.fromDateTimeIndex(i).toChronoField(),
                    odt.range(Precision.fromDateTimeIndex(i).toChronoField()).getMinimum(),
                )
        }
        return DateTime(odt, this.precision)
    }

    @JsExport.Ignore
    fun expandPartialMin(precision: Precision?): DateTime {
        val odt = this.dateTime.plusYears(0)
        return DateTime(odt, if (precision == null) Precision.MILLISECOND else precision)
    }

    @JsExport.Ignore
    fun expandPartialMax(precision: Precision?): DateTime {
        var odt = this.dateTime.plusYears(0)
        for (i in this.precision.toDateTimeIndex() + 1..6) {
            if (i <= precision!!.toDateTimeIndex()) {
                odt =
                    odt.with(
                        Precision.fromDateTimeIndex(i).toChronoField(),
                        odt.range(Precision.fromDateTimeIndex(i).toChronoField()).getMaximum(),
                    )
            } else {
                odt =
                    odt.with(
                        Precision.fromDateTimeIndex(i).toChronoField(),
                        odt.range(Precision.fromDateTimeIndex(i).toChronoField()).getMinimum(),
                    )
            }
        }
        return DateTime(odt, if (precision == null) Precision.MILLISECOND else precision)
    }

    @JsExport.Ignore
    override fun isUncertain(p: Precision): kotlin.Boolean {
        var precision = p
        if (precision == Precision.WEEK) {
            precision = Precision.DAY
        }

        return this.precision.toDateTimeIndex() < precision.toDateTimeIndex()
    }

    @JsExport.Ignore
    override fun getUncertaintyInterval(p: Precision): Interval {
        val start = expandPartialMin(p)
        val end = expandPartialMax(p).expandPartialMinFromPrecision(p)
        return Interval(start, true, end, true)
    }

    @JsExport.Ignore
    override fun roundToPrecision(precision: Precision, useCeiling: kotlin.Boolean): BaseTemporal {
        var precision = precision
        val originalPrecision = this.precision
        val originalOffsetDateTime =
            TemporalHelper.truncateToPrecision(this.dateTime, originalPrecision)
        precision =
            precision.weekAsDay() // Precision.WEEK is treated as Precision.DAY for the purposes of
        // rounding
        if (precision.toDateTimeIndex() < originalPrecision.toDateTimeIndex()) {
            val floorOffsetDateTime =
                TemporalHelper.truncateToPrecision(originalOffsetDateTime, precision)
            if (useCeiling && floorOffsetDateTime != originalOffsetDateTime) {
                val ceilingOffsetDateTime = floorOffsetDateTime.plus(1, precision.toChronoUnit())
                return DateTime(ceilingOffsetDateTime, precision)
            } else {
                return DateTime(floorOffsetDateTime, precision)
            }
        } else {
            return DateTime(originalOffsetDateTime, originalPrecision)
        }
    }

    override fun compare(other: BaseTemporal, forSort: kotlin.Boolean): Int? {
        // Seconds and milliseconds are combined as a single precision using a decimal (Equal,
        // Equivalent, Greater, Less), so a value given to seconds compares as one with 0
        // milliseconds instead of having no value at millisecond precision. A value given to
        // seconds can still hold milliseconds (withPrecision keeps them), so they are dropped
        // first.
        if (other is DateTime && mixesSecondsAndMilliseconds(other)) {
            return this.toMilliseconds()
                .compareToPrecision(other.toMilliseconds(), Precision.MILLISECOND)
        }

        val differentPrecisions = this.precision != other.precision

        if (differentPrecisions) {
            val result =
                this.compareToPrecision(
                    other,
                    Precision.getHighestDateTimePrecision(this.precision, other.precision),
                )
            if (result == null && forSort) {
                return if (this.precision.toDateTimeIndex() > other.precision.toDateTimeIndex()) 1
                else -1
            }
            return result
        } else {
            return compareToPrecision(other, this.precision)
        }
    }

    @JsExport.Ignore
    fun getNormalized(precision: Precision): OffsetDateTime {
        return getNormalized(precision, zoneOffset)
    }

    @JsExport.Ignore
    fun getNormalized(precision: Precision, nullableZoneOffset: ZoneOffset?): OffsetDateTime {
        if (precision.toDateTimeIndex() > Precision.DAY.toDateTimeIndex()) {
            if (nullableZoneOffset != null) {
                return dateTime.withOffsetSameInstant(nullableZoneOffset)
            }

            throw IllegalStateException("There must be a non-null offset!")
        }

        return dateTime
    }

    @JsExport.Ignore
    override fun compareToPrecision(other: BaseTemporal, p: Precision): Int? {
        var precision = p
        val leftMeetsPrecisionRequirements =
            this.precision.toDateTimeIndex() >= precision.toDateTimeIndex()
        val rightMeetsPrecisionRequirements =
            other.precision.toDateTimeIndex() >= precision.toDateTimeIndex()

        // adjust dates to evaluation offset
        val leftDateTime = this.getNormalized(precision)
        val rightDateTime = (other as DateTime).getNormalized(precision, this.zoneOffset)

        if (!leftMeetsPrecisionRequirements || !rightMeetsPrecisionRequirements) {
            precision = Precision.getLowestDateTimePrecision(this.precision, other.precision)
        }

        for (i in 0..<precision.toDateTimeIndex() + 1) {
            val leftComp = leftDateTime.get(Precision.getDateTimeChronoFieldFromIndex(i))
            val rightComp = rightDateTime.get(Precision.getDateTimeChronoFieldFromIndex(i))
            if (leftComp > rightComp) {
                return 1
            } else if (leftComp < rightComp) {
                return -1
            }
        }

        if (leftMeetsPrecisionRequirements && rightMeetsPrecisionRequirements) {
            return 0
        }

        return null
    }

    override fun compareTo(other: BaseTemporal): Int {
        return this.compare(other, true)!!
    }

    /** This value at millisecond precision, with nothing finer than its own precision kept. */
    private fun toMilliseconds() =
        DateTime(TemporalHelper.truncateToPrecision(dateTime, precision), Precision.MILLISECOND)

    /** One value is given to seconds and the other to milliseconds. */
    private fun mixesSecondsAndMilliseconds(other: DateTime) =
        this.precision != other.precision &&
            this.precision in SECONDS_OR_MILLISECONDS &&
            other.precision in SECONDS_OR_MILLISECONDS

    private var hash = 0

    override fun hashCode(): Int {
        var result = hash
        if (result == 0) {
            result = listOf(dateTime, precision).hashCode()
            hash = result
        }
        return result
    }

    override fun equals(other: Any?): kotlin.Boolean =
        this === other ||
            (other is DateTime && dateTime == other.dateTime && precision == other.precision)

    override fun toStringInner(): kotlin.String {
        when (precision) {
            Precision.YEAR -> return dateTime.getYear().toPaddedString(4)
            Precision.MONTH ->
                return "${
                    dateTime.getYear().toPaddedString(4)
                }-${
                    dateTime.getMonthValue().toPaddedString(2)
                }"
            Precision.DAY ->
                return "${
                    dateTime.getYear().toPaddedString(4)
                }-${
                    dateTime.getMonthValue().toPaddedString(2)
                }-${
                    dateTime.getDayOfMonth().toPaddedString(2)
                }"
            Precision.HOUR ->
                return "${
                dateTime.getYear().toPaddedString(4)
            }-${
                dateTime.getMonthValue().toPaddedString(2)
            }-${
                dateTime.getDayOfMonth().toPaddedString(2)
            }T${
                dateTime.getHour().toPaddedString(2)
            }"
            Precision.MINUTE ->
                return "${
                    dateTime.getYear().toPaddedString(4)
                }-${
                    dateTime.getMonthValue().toPaddedString(2)
                }-${
                    dateTime.getDayOfMonth().toPaddedString(2)
                }T${
                    dateTime.getHour().toPaddedString(2)
                }:${
                    dateTime.getMinute().toPaddedString(2)
                }"
            Precision.SECOND ->
                return "${
                    dateTime.getYear().toPaddedString(4)
                }-${
                    dateTime.getMonthValue().toPaddedString(2)
                }-${
                    dateTime.getDayOfMonth().toPaddedString(2)
                }T${
                    dateTime.getHour().toPaddedString(2)
                }:${
                    dateTime.getMinute().toPaddedString(2)
                }:${
                    dateTime.getSecond().toPaddedString(2)
                }"
            else -> {
                val offsetSeconds = this.zoneOffset.getTotalSeconds()
                return "${
                    dateTime.getYear().toPaddedString(4)
                }-${
                    dateTime.getMonthValue().toPaddedString(2)
                }-${
                    dateTime.getDayOfMonth().toPaddedString(2)
                }T${
                    dateTime.getHour().toPaddedString(2)
                }:${
                    dateTime.getMinute().toPaddedString(2)
                }:${
                    dateTime.getSecond().toPaddedString(2)
                }.${
                    dateTime.get(precision.toChronoField()).toPaddedString(3)
                }${if (offsetSeconds >= 0) "+" else "-"}${
                    (abs(offsetSeconds) / 3600).toPaddedString(2)
                }:${
                    ((abs(offsetSeconds) % 3600) / 60).toPaddedString(2)
                }"
            }
        }
    }

    override fun toString(): kotlin.String {
        return "@${toStringInner()}"
    }

    // conversion functions
    @JsExport.Ignore
    fun toJavaDate(): Date {
        return dateFrom(dateTime.toInstant())
    }

    fun toDateString(): kotlin.String {
        return dateTimeFormatterIsoOffsetDateTimeFormat(dateTime)
    }

    companion object {
        private fun toZoneOffset(offsetAsBigDecimal: BigDecimal): ZoneOffset {
            return zoneOffsetOfHoursMinutes(
                offsetAsBigDecimal.toInt(),
                BigDecimal(60).multiply(offsetAsBigDecimal.remainder(ONE)).toInt(),
            )
        }
    }
}
