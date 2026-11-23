package dev.pcrm.data

import java.time.Instant

private fun iso(at: Long?): String = at?.let { Instant.ofEpochMilli(it).toString() }.orEmpty()

private fun csv(v: String): String = if (v.any { it in ",\"\n\r" }) "\"" + v.replace("\"", "\"\"") + "\"" else v

/** One row per person, for spreadsheets. */
suspend fun PcrmDao.exportCsv(): String {
    val tierName = tiersNow().associate { it.id to it.name }
    val phones = phonesNow().groupBy { it.personId }
    val sb = StringBuilder("Name,Tier,Last contacted,Last channel,Phones,Instagram,Birthday,Other dates,Next time,Notes\r\n")
    for (p in peopleNow().sortedBy { it.name.lowercase() }) {
        sb.append(
            listOf(
                p.name, p.tierId?.let { tierName[it] }.orEmpty(), iso(p.lastContactAt), p.lastChannel?.label.orEmpty(),
                phones[p.id].orEmpty().joinToString("; ") { it.number }, p.igUsername.orEmpty(), p.birthday.orEmpty(),
                personDates(p).filter { !it.isBirthday }.joinToString("; ") { "${it.label} ${it.date}" },
                p.nextTime, p.note,
            ).joinToString(",") { csv(it) }
        ).append("\r\n")
    }
    return sb.toString()
}
