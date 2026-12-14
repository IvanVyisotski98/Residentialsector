package by.mvd.residential.service

import by.mvd.residential.model.entity.*
import java.io.ByteArrayOutputStream
import java.util.zip.ZipEntry
import java.util.zip.ZipOutputStream
import javax.xml.stream.XMLOutputFactory

/** Файл формируется в памяти. Все поля карточки — текстовые ячейки, включая телефоны и даты обхода. */
object CitizenWorkbook {
    private const val MAIN = "http://schemas.openxmlformats.org/spreadsheetml/2006/main"
    private const val REL = "http://schemas.openxmlformats.org/officeDocument/2006/relationships"
    private const val PKG = "http://schemas.openxmlformats.org/package/2006/relationships"
    private val columns = listOf("ФИО", "Дата рождения", "Пол", "Телефон", "Место работы", "Область",
        "Населённый пункт", "Улица", "Дом", "Квартира", "Статус помещения", "Дата обхода",
        "Сведения о проживающих", "Примечания", "Владелец оружия", "На учёте как притон")
    private val widths = listOf(38,19,14,24,32,28,30,30,12,13,23,18,44,44,22,25)
    private val literalEscape = Regex("_([xX][0-9a-fA-F]{4}_)")
    private val invalidXml = Regex("[\\x00-\\x08\\x0B\\x0C\\x0E-\\x1F\\uFFFE\\uFFFF]")

    private fun values(r: SectorLog) = listOf(r.fullName, r.birthDate,
        when (r.sex) { CitizenSex.MALE -> "Мужской"; CitizenSex.FEMALE -> "Женский"; null -> "" },
        r.phone, r.workPlace, r.region, r.city, r.street, r.house, r.apartment.orEmpty(),
        when (r.premisesStatus) {
            PremisesStatus.VACANT -> "Пустующее"
            PremisesStatus.ABANDONED -> "Заброшенное"
            else -> "Жилое"
        }, r.date, r.residentsInfo, r.notes, if (r.hasWeapon) "Да" else "Нет", if (r.isWatchListed) "Да" else "Нет")

    fun write(records: List<SectorLog>): ByteArray {
        val out = ByteArrayOutputStream()
        ZipOutputStream(out).use { zip ->
            fun part(name: String, xml: String) {
                zip.putNextEntry(ZipEntry(name))
                zip.write(xml.trimIndent().toByteArray())
                zip.closeEntry()
            }
            part("[Content_Types].xml", """
                <Types xmlns="http://schemas.openxmlformats.org/package/2006/content-types">
                  <Default Extension="rels" ContentType="application/vnd.openxmlformats-package.relationships+xml"/>
                  <Default Extension="xml" ContentType="application/xml"/>
                  <Override PartName="/xl/workbook.xml" ContentType="application/vnd.openxmlformats-officedocument.spreadsheetml.sheet.main+xml"/>
                  <Override PartName="/xl/worksheets/sheet1.xml" ContentType="application/vnd.openxmlformats-officedocument.spreadsheetml.worksheet+xml"/>
                  <Override PartName="/xl/styles.xml" ContentType="application/vnd.openxmlformats-officedocument.spreadsheetml.styles+xml"/>
                </Types>""")
            part("_rels/.rels", """<Relationships xmlns="$PKG"><Relationship Id="rId1" Type="$REL/officeDocument" Target="xl/workbook.xml"/></Relationships>""")
            part("xl/workbook.xml", """<workbook xmlns="$MAIN" xmlns:r="$REL"><sheets><sheet name="Граждане" sheetId="1" r:id="rId1"/></sheets></workbook>""")
            part("xl/_rels/workbook.xml.rels", """
                <Relationships xmlns="$PKG">
                  <Relationship Id="rId1" Type="$REL/worksheet" Target="worksheets/sheet1.xml"/>
                  <Relationship Id="rId2" Type="$REL/styles" Target="styles.xml"/>
                </Relationships>""")
            part("xl/styles.xml", """
                <styleSheet xmlns="$MAIN">
                  <fonts count="2"><font><sz val="11"/><name val="Calibri"/></font><font><b/><sz val="11"/><color rgb="FFFFFFFF"/><name val="Calibri"/></font></fonts>
                  <fills count="4"><fill><patternFill patternType="none"/></fill><fill><patternFill patternType="gray125"/></fill>
                    <fill><patternFill patternType="solid"><fgColor rgb="FF174565"/><bgColor indexed="64"/></patternFill></fill>
                    <fill><patternFill patternType="solid"><fgColor rgb="FFEAF4F6"/><bgColor indexed="64"/></patternFill></fill>
                  </fills>
                  <borders count="1"><border><left/><right/><top/><bottom/><diagonal/></border></borders>
                  <cellStyleXfs count="1"><xf numFmtId="0" fontId="0" fillId="0" borderId="0"/></cellStyleXfs>
                  <cellXfs count="4">
                    <xf numFmtId="0" fontId="0" fillId="0" borderId="0" xfId="0"/>
                    <xf numFmtId="0" fontId="1" fillId="2" borderId="0" xfId="0" applyFont="1" applyFill="1" applyAlignment="1"><alignment vertical="center"/></xf>
                    <xf numFmtId="49" fontId="0" fillId="0" borderId="0" xfId="0" applyAlignment="1"><alignment wrapText="1" vertical="top"/></xf>
                    <xf numFmtId="49" fontId="0" fillId="3" borderId="0" xfId="0" applyFill="1" applyAlignment="1"><alignment wrapText="1" vertical="top"/></xf>
                  </cellXfs>
                  <cellStyles count="1"><cellStyle name="Normal" xfId="0" builtinId="0"/></cellStyles>
                </styleSheet>""")
            zip.putNextEntry(ZipEntry("xl/worksheets/sheet1.xml"))
            val x = XMLOutputFactory.newFactory().createXMLStreamWriter(zip, "UTF-8")
            fun attr(key: String, value: Any) = x.writeAttribute(key, value.toString())
            x.writeStartElement("worksheet")
            x.writeDefaultNamespace(MAIN)
            val range = "A1:P${records.size + 1}"
            x.writeEmptyElement("dimension"); attr("ref", range)
            x.writeStartElement("sheetViews"); x.writeStartElement("sheetView"); attr("workbookViewId", 0)
            x.writeEmptyElement("pane"); attr("xSplit", 1); attr("ySplit", 1); attr("topLeftCell", "B2")
            attr("activePane", "bottomRight"); attr("state", "frozen")
            x.writeEndElement(); x.writeEndElement()
            x.writeStartElement("cols")
            widths.forEachIndexed { index, width ->
                x.writeEmptyElement("col"); attr("min", index + 1); attr("max", index + 1)
                attr("width", width); attr("customWidth", 1)
            }
            x.writeEndElement()
            x.writeStartElement("sheetData")
            fun row(n: Int, fields: List<String>) {
                x.writeStartElement("row"); attr("r", n)
                if (n == 1) { attr("ht", 28); attr("customHeight", 1) }
                fields.forEachIndexed { index, text ->
                    x.writeStartElement("c"); attr("r", "${'A' + index}$n"); attr("t", "inlineStr")
                    attr("s", if (n == 1) 1 else 2 + n % 2)
                    x.writeStartElement("is"); x.writeStartElement("t")
                    x.writeAttribute("xml", "http://www.w3.org/XML/1998/namespace", "space", "preserve")
                    x.writeCharacters(literalEscape.replace(invalidXml.replace(text, "")) { "_x005F_" + it.groupValues[1] })
                    x.writeEndElement(); x.writeEndElement(); x.writeEndElement()
                }
                x.writeEndElement()
            }
            row(1, columns)
            records.forEachIndexed { i, record -> row(i + 2, values(record)) }
            x.writeEndElement()
            x.writeEmptyElement("autoFilter"); attr("ref", range)
            x.writeEndElement()
            x.close()
            zip.closeEntry()
        }
        return out.toByteArray()
    }
}
