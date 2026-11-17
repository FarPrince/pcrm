package dev.pcrm.data

import org.json.JSONArray
import org.json.JSONObject
import java.time.Instant

private fun iso(at: Long?): String = at?.let { Instant.ofEpochMilli(it).toString() }.orEmpty()

/** Everything the app stores, as one readable JSON document. */
suspend fun PcrmDao.exportJson(): String {
    val tiers = tiersNow()
    val people = peopleNow()
    val accounts = accountsNow()
    val tierName = tiers.associate { it.id to it.name }
    val personName = people.associate { it.id to it.name }
    val phones = phonesNow().groupBy { it.personId }
    val root = JSONObject().put("exportedAt", iso(System.currentTimeMillis()))
    root.put("tiers", JSONArray(tiers.map { JSONObject().put("name", it.name).put("cadenceDays", it.cadenceDays) }))
    root.put("people", JSONArray(people.map { p ->
        JSONObject()
            .put("name", p.name)
            .put("tier", p.tierId?.let { tierName[it] } ?: JSONObject.NULL)
            .put("phones", JSONArray(phones[p.id].orEmpty().map { it.number }))
            .put("instagram", p.igUsername ?: JSONObject.NULL)
            .put("birthday", p.birthday ?: JSONObject.NULL)
            .put("dates", JSONArray(personDates(p).filter { !it.isBirthday }.map { JSONObject().put("label", it.label).put("date", it.date) }))
            .put("lastContactedAt", p.lastContactAt?.let { iso(it) } ?: JSONObject.NULL)
            .put("lastChannel", p.lastChannel?.label ?: JSONObject.NULL)
            .put("nextTime", p.nextTime)
            .put("note", p.note)
    }))
    root.put("interactions", JSONArray(interactionsNow().sortedBy { it.at }.map { i ->
        JSONObject()
            .put("person", i.personId?.let { personName[it] } ?: JSONObject.NULL)
            .put("channel", i.channel.label).put("direction", i.direction.name)
            .put("at", iso(i.at)).put("source", i.source.name)
    }))
    root.put("accounts", JSONArray(accounts.map { a ->
        JSONObject()
            .put("channel", a.channel.label).put("name", a.displayName)
            .put("person", a.personId?.let { personName[it] } ?: JSONObject.NULL)
            .put("isGroup", a.isGroup).put("ignored", a.ignored)
    }))
    return root.toString(2)
}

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
