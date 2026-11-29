package ru.jeland.os.navigation.comaps

import java.util.Locale

internal data class CoMapsAddress(val street:String,val house:String)

private const val HOUSE_PATTERN = """[0-9]+\p{L}?(?:\s*(?:[/\-]|корп(?:ус)?\.?|стр(?:оение)?\.?)\s*[0-9]+\p{L}?)*"""
private val addressTitle = Regex("""^(.+?),\s*($HOUSE_PATTERN)$""", RegexOption.IGNORE_CASE)
private val addressQuery = Regex("""^(.+?)[,\s]+($HOUSE_PATTERN)(?:[,\s]+(.+))?$""", RegexOption.IGNORE_CASE)
private val streetType = Regex("""^(?:ул(?:ица)?|просп(?:ект)?|пер(?:еулок)?|бульвар|пл(?:ощадь)?)\.?\s+""")
private val streetWord = Regex("""[\p{L}\p{N}]+""")
private val houseSuffix = Regex("""\s*(корп(?:ус)?|стр(?:оение)?)\.?\s*""")
private val housePart = Regex("""[0-9]+|[^0-9]+""")

internal fun coMapsAddress(title:String):CoMapsAddress? {
    val match=addressTitle.matchEntire(title.trim())?:return null
    return CoMapsAddress(match.groupValues[1].trim(),match.groupValues[2])
}

private fun normalized(text:String)=text.lowercase(Locale.ROOT).replace('ё','е').trim().replace(Regex("""\s+""")," ")
private fun streetName(text:String)=normalized(text).replace(streetType,"")
private fun houseNumber(text:String)=normalized(text).replace(houseSuffix) {
    if(it.groupValues[1].startsWith("к"))"к"else"с"
}.replace(" ","")

/** CoMaps applies prefix matching to the final token, so also query with the street last. */
internal class CoMapsAddressSearch(query:String) {
    private val parsed=addressQuery.matchEntire(query)?.takeIf {it.groupValues[1].count(Char::isLetter)>=3}
    private val house=parsed?.groupValues?.get(2)?.let(::houseNumber)
    private val streetPrefix=parsed?.groupValues?.get(1)?.let {
        streetWord.findAll(streetName(it)).map {word->word.value}.toList()
    }.orEmpty()
    val prefixQuery:String?=parsed?.groupValues?.let {parts->
        listOf(parts[3].trim(),parts[2],parts[1].trim()).filter {it.isNotEmpty()}.joinToString(" ")
    }

    fun rank(results:List<CoMapsResult>):List<CoMapsResult> {
        val closestFirst=compareBy<CoMapsResult> {it.place.distanceMetres?:Double.POSITIVE_INFINITY}
        val addresses=results.mapNotNull {result->
            if(result.suggestion!=null)return@mapNotNull null
            val address=coMapsAddress(result.place.name)?:return@mapNotNull null
            AddressRow(result,streetName(address.street) to normalized(result.place.locality),houseNumber(address.house))
        }
        val prefixMatches=if(streetPrefix.isEmpty())emptyList()else addresses.filter {row->
            val words=streetWord.findAll(row.street.first).map {it.value}.toList()
            words.windowed(streetPrefix.size).any {window->
                streetPrefix.zip(window).all {(prefix,word)->word.startsWith(prefix)}
            }
        }
        val addressRows=prefixMatches.ifEmpty {addresses}
        val unique=addressRows.sortedWith(compareBy {it.result.place.distanceMetres?:Double.POSITIVE_INFINITY})
            .distinctBy {it.street to it.house}
        val streets=unique.groupBy {it.street}.values.sortedBy {group->group.first().result.place.distanceMetres?:Double.POSITIVE_INFINITY}
        val ordered=streets.flatMap {group->group.sortedWith {a,b->compareHouseNumbers(a.house,b.house)}}
        val others=results.filter {it.suggestion==null&&coMapsAddress(it.place.name)==null}
            .distinctBy {Triple(normalized(it.place.name),normalized(it.place.locality),it.place.point)}
        val suggestions=results.filter {it.suggestion!=null}.distinctBy {normalized(it.suggestion.orEmpty())}
        if(ordered.isEmpty())return suggestions+others
        val (exact,remaining)=ordered.partition {it.house==house}
        return exact.map {it.result}+remaining.map {it.result}+others.sortedWith(closestFirst)+suggestions
    }

    private data class AddressRow(val result:CoMapsResult,val street:Pair<String,String>,val house:String)
}

private fun compareHouseNumbers(first:String,second:String):Int {
    val a=housePart.findAll(first).map {it.value}.toList()
    val b=housePart.findAll(second).map {it.value}.toList()
    for(index in 0 until minOf(a.size,b.size)) {
        val number=a[index].toLongOrNull()
        val other=b[index].toLongOrNull()
        val order=if(number!=null&&other!=null)number.compareTo(other)else a[index].compareTo(b[index])
        if(order!=0)return order
    }
    return a.size.compareTo(b.size)
}
