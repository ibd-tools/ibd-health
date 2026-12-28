package io.github.ibd_tools.ibdhealth

import java.util.Locale

/**
 * Test names of English-language reports (UK and US spelling, common abbreviations) for the built-in parameters.
 * Only general terms, no laboratory's catalogue. A name listed here is never enough on its own: [ParamMatcher] also wants a unit that
 * measures the same quantity and a reference range like the known ones, otherwise the user is asked.
 *
 * Left out on purpose, because they are other quantities or ambiguous: BUN / urea nitrogen (not urea), total T3 / T4, 25-OH vitamin D2 / D3 alone,
 * plasma haemoglobin, direct bilirubin, red cell folate, high-sensitivity CRP, iron-binding capacity, PT, “Cr”, “Protein”.
 */
object EnglishTests {
    /**
     * One parameter per line: stored name = names; “?” before the stored name: the same name is also common for urine or stool, “!”: also for
     * another test in blood (direct bilirubin, 1,25-OH vitamin D, folate in red cells). Both need a fitting range.
     */
    private const val TABLE = """
?Hämoglobin=haemoglobin|hemoglobin|hgb|haemoglobin concentration|hemoglobin concentration
Hämatokrit=haematocrit|hematocrit|hct|packed cell volume|pcv
?Leukozyten=wcc|leucocytes|leukocytes|leucocyte count|leukocyte count|wbc|wbc count|white blood cells|white blood cell count|white cell count|white cells|white blood count|total wbc|total white cell count|white blood cell wbc count
?Erythrozyten=rcc|erythrocytes|rbc|rbc count|red blood cells|red blood cell count|red blood cell rbc count|red cell count|red cells|erythrocyte count
Thrombozyten=platelets|platelet count|plt|plt count|thrombocytes
MCV=mean corpuscular volume|mean cell volume|mean corpuscular volume mcv|mean cell volume mcv
MCH=mean corpuscular haemoglobin|mean corpuscular hemoglobin|mean cell haemoglobin|mean cell hemoglobin|mean corpuscular haemoglobin mch|mean cell haemoglobin mch|mean corpusc haemoglobin mch
MCHC=mean corpuscular haemoglobin concentration|mean corpuscular hemoglobin concentration|mean cell haemoglobin concentration|mean cell hemoglobin concentration|mean corpuscular haemoglobin concentration mchc|mean corpusc hb conc mchc
MPV=mean platelet volume
Erythrozytenverteilungsbreite=rdw|rdw cv|red cell distribution width|red blood cell distribution width
Neutrophile Anteil=neutrophils|neutrophil|neut|neutrophils percent|neutrophil percentage
Neutrophile absolut=neutrophils|neutrophil|neut|neutrophil count|neutrophils absolute|absolute neutrophils|neutrophils abs|absolute neutrophil count|anc|neutrophils count
Lymphozyten Anteil=lymphocytes|lymphs|lymph|lymphocytes percent|lymphocyte percentage
Lymphozyten absolut=lymphocytes|lymphs|lymph|lymphocyte count|lymphocytes absolute|absolute lymphocytes|lymphs absolute|absolute lymphocyte count|lymphocytes count
Monozyten Anteil=monocytes|monos|mono|monocytes percent|monocyte percentage
Monozyten absolut=monocytes|monos|mono|monocyte count|monocytes absolute|absolute monocytes|monos absolute|absolute monocyte count|monocytes count
Eosinophile Anteil=eosinophils|eos|eosinophils percent|eosinophil percentage
Eosinophile absolut=eosinophils|eos|eosinophil count|eosinophils absolute|absolute eosinophils|eos absolute|absolute eosinophil count|eosinophils count
Basophile Anteil=basophils|basos|baso|basophils percent|basophil percentage
Basophile absolut=basophils|basos|baso|basophil count|basophils absolute|absolute basophils|baso absolute|basos absolute|absolute basophil count|basophils count
Unreife Granulozyten absolut=immature granulocytes absolute|absolute immature granulocytes|immature granulocyte count|immature grans abs
Retikulozyten=reticulocytes|reticulocyte count|retic|retics
CRP=crp|crp quantitative|crp quant|c reactive protein|c reactive protein quant|c reactive protein quantitative
?Calprotectin=calprotectin
Calprotectin=faecal calprotectin|fecal calprotectin|calprotectin faecal|calprotectin fecal|calprotectin stool|stool calprotectin|calprotectin faeces|calprotectin feces|calprotectin in stool|calprotectin in faeces
Ferritin=ferritin
?Eisen=iron|iron total|total iron|serum iron
Transferrinsättigung=transferrin saturation|transferrin sat|transferrin satn|iron sat|iron saturation|tsat|transferrin saturation index|iron binding satn|iron binding saturation
?Albumin=albumin
Gesamteiweiß=total protein|protein total
GPT (ALT)=alt|alanine aminotransferase|alanine transaminase|alt sgpt|sgpt|sgpt alt|alanine aminotransferase alt
GOT (AST)=ast|aspartate aminotransferase|aspartate transaminase|ast sgot|sgot|sgot ast|aspartate aminotransferase ast
Gamma-GT=ggt|gamma gt|gamma glutamyl transferase|gamma glutamyltransferase|gamma glutamyl transpeptidase|ggtp
Alkalische Phosphatase=alkaline phosphatase|alk phos|alp|alkaline phosphatase alp
Bilirubin=total bilirubin|bilirubin total|t bili|bili total
!Bilirubin=bilirubin
Cholinesterase=cholinesterase
LDH=ldh|lactate dehydrogenase
Lipase=lipase
Kreatinkinase (CK)=ck|creatine kinase|creatine kinase total|cpk|creatine phosphokinase
?Kreatinin=creatinine
eGFR=egfr|estimated gfr|gfr estimated|estimated glomerular filtration rate|egfr ckd epi|egfrcreat ckd epi 2021
?Harnstoff=urea
?Harnsäure=uric acid|urate
?Natrium=sodium
?Kalium=potassium
?Calcium=calcium|calcium total|total calcium
?Phosphat=phosphate|phosphorus|inorganic phosphate|phosphorus inorganic
?Glukose=glucose|blood glucose|glucose fasting|fasting glucose|fasting blood glucose|fasting plasma glucose
Cholesterin gesamt=cholesterol|total cholesterol|cholesterol total
HDL-Cholesterin=hdl|hdl cholesterol|hdl c|cholesterol hdl
LDL-Cholesterin=ldl|ldl cholesterol|ldl c|cholesterol ldl|ldl calculated|ldl cholesterol calculated|ldl cholesterol calc|ldl calculation|ldl chol calc nih
Non-HDL-Cholesterin=non hdl cholesterol|non hdl c|cholesterol non hdl
Triglyceride=triglycerides|triglyceride
HbA1c=haemoglobin a1c|hemoglobin a1c|hba1c|a1c|glycated haemoglobin|glycated hemoglobin|glycated hb|glycated hb hba1c|hb a1c
HbA1c (IFCC)=haemoglobin a1c|hemoglobin a1c|hba1c|a1c|glycated haemoglobin|glycated hemoglobin|hba1c ifcc|glycated hb|glycated hb hba1c|hb a1c
Vitamin B12=vitamin b12|b12|cobalamin|cobalamin vitamin b12|vitamin b12 level
Holo-Transcobalamin=holotranscobalamin|active b12|active vitamin b12
25-OH-Vitamin D=25 oh vitamin d|25 hydroxyvitamin d|25 hydroxy vitamin d|vitamin d 25 hydroxy|vitamin d 25 oh|vitamin d 25 oh total|25 oh vitamin d total|vitamin d 25 hydroxy total|25 hydroxyvitamin d total|total 25 hydroxyvitamin d|total 25 oh vitamin d|vitamin d 25 oh total ia|25 oh vit d|25 oh vit d d2 d3
!25-OH-Vitamin D=vitamin d|vitamin d total|total vitamin d|vit d
!Folsäure=folate|folic acid|folsäure|folat
Folsäure=serum folate|folate serum|serum folic acid|folic acid serum|plasma folate|folsäure im serum|folsäure serum
BSG=esr|erythrocyte sedimentation rate|sed rate|sedimentation rate|esr westergren|sedimentation rate westergren|sed rate westergren|bsg|blutsenkung|blutsenkungsgeschwindigkeit|blutkörperchensenkungsgeschwindigkeit
TSH=tsh|thyroid stimulating hormone|thyrotropin
FT3=free t3|t3 free|free triiodothyronine|triiodothyronine free
FT4=free t4|t4 free|free thyroxine|thyroxine free|t4 free direct
INR=inr|international normalised ratio|international normalized ratio
aPTT=aptt|ptt|activated partial thromboplastin time|partial thromboplastin time
IgA=immunoglobulin a|immunoglobulin a quantitative
IgG=immunoglobulin g|immunoglobulin g quantitative
IgM=immunoglobulin m|immunoglobulin m quantitative
Infliximab-Spiegel=infliximab level|infliximab drug level|infliximab trough level|infliximab concentration
Adalimumab-Spiegel=adalimumab level|adalimumab drug level|adalimumab trough level|adalimumab concentration
Ustekinumab-Spiegel=ustekinumab level|ustekinumab drug level|ustekinumab trough level|ustekinumab concentration
Vedolizumab-Spiegel=vedolizumab level|vedolizumab drug level|vedolizumab trough level|vedolizumab concentration
"""

    /** [ambiguous]: the name alone does not say from which specimen or ([otherTest]) which test it is. */
    data class Hit(val ziel: String, val ambiguous: Boolean, val otherTest: Boolean = false)

    private val BY_NAME: Map<String, List<Hit>> = HashMap<String, MutableList<Hit>>().also { m ->
        for (l in TABLE.trim().lines()) {
            val hit = Hit(l.substringBefore('=').trimStart('?', '!'), l[0] in "?!", l[0] == '!')
            for (n in l.substringAfter('=').split('|').map(ParamMatcher::normName).distinct()) m.getOrPut(n) { ArrayList() } += hit
        }
    }
    internal val table: Map<String, List<Hit>> get() = BY_NAME

    /** “Creatinine, Serum”, “Serum creatinine”: names the specimen all chemistry parameters are measured in. */
    private val SERUM = Regex("""^(?:serum|plasma)\s+|[\s,(]+(?:serum|plasma|serum/plasma|serum or plasma)\)?$""", RegexOption.IGNORE_CASE)
    /** In serum or plasma these are another test (free haemoglobin) or not measured at all. */
    private val CELLULAR = setOf("Hämoglobin", "Hämatokrit", "Leukozyten", "Erythrozyten", "Thrombozyten", "MCV", "MCH", "MCHC", "HbA1c", "HbA1c (IFCC)", "Calprotectin")

    private val BRACKETS = Regex("""\s*\[[^\]]*]""")
    private val IN_BLOOD = Regex("""\s+(?:in|of)\s+(?:venous\s+)?blood$""", RegexOption.IGNORE_CASE)
    private val IN_SERUM = Regex("""\s+in\s+(?:serum or plasma|serum/plasma|serum|plasma)$""", RegexOption.IGNORE_CASE)
    private val LEVEL = Regex("""\s+(?:levels?|content)$""", RegexOption.IGNORE_CASE)

    /** Also “Serum ferritin level”, “Platelets [#/volume] in Blood”. Urine and other specimens are never dropped from a name. */
    fun find(name: String): List<Hit> {
        val t = name.trim().trimEnd(':', '*')
        findPlain(t).ifEmpty { null }?.let { return it }
        val s = t.replace(BRACKETS, "").trim()
        if (IN_BLOOD.containsMatchIn(s)) return findPlain(s.replace(IN_BLOOD, "")).map { it.copy(ambiguous = it.otherTest) }
        if (IN_SERUM.containsMatchIn(s)) return findPlain("Serum " + s.replace(IN_SERUM, ""))
        return findPlain(s).ifEmpty { findPlain(s.replace(LEVEL, "")) }
    }

    private fun findPlain(t: String): List<Hit> {
        BY_NAME[ParamMatcher.normName(t)]?.let { return it }
        val plain = t.replace(SERUM, "").trim()
        if (plain == t || plain.isEmpty()) return emptyList()
        return BY_NAME[ParamMatcher.normName(plain)].orEmpty().filter { it.ziel !in CELLULAR }.map { it.copy(ambiguous = it.otherTest) }
    }

    private val THOUSAND = Regex("""^(?:k|thou|thous|thousand|(?:x|×)?10(?:\^|\*|e|\*\*)?\(?0?3\)?)/(ul|mm3|mm\^3|cumm|mcl)$""")
    private val MILLION = Regex("""^(?:m|mil|mill|million|(?:x|×)?10(?:\^|\*|e|\*\*)?\(?0?6\)?)/(ul|mm3|mm\^3|cumm|mcl)$""")
    private val CELLS = Regex("""^cells?/(?:ul|mm3|mm\^3|cumm|mcl)$""")
    private val PER_LITRE = Regex("""^(?:x|×)?10(?:\^|\*|e|\*\*)?\(?0?(9|12)\)?/l$""")

    private val SHORT_POWER = Regex("""^(?:x|×)?(?:10)?e0?(9|12)/l$""")
    /** Counts per litre in other spellings: “x E9/L” (Canada), “Gpt/l” and “Tpt/l” (eastern Germany). */
    fun perLitre(unit: String): String? {
        val u = unit.lowercase(Locale.ROOT).filter { !it.isWhitespace() }
        return SHORT_POWER.matchEntire(u)?.let { "10^${it.groupValues[1]}/l" } ?: when (u) { "gpt/l" -> "10^9/l"; "tpt/l" -> "10^12/l"; else -> null }
    }
    fun isEnzyme(ziel: String) = ziel in ENZYMES

    /** Usual English spelling of a unit in the spelling of the table (“K/uL” → “10^3/µl”); null if there is nothing to translate. */
    fun unit(unit: String, ziel: String): String? {
        val u = unit.trim().lowercase(Locale.ROOT).replace('µ', 'u').replace('μ', 'u').replace("³", "3").replace("⁹", "9").replace("¹²", "12").replace("⁶", "6").filter { !it.isWhitespace() }
        THOUSAND.matchEntire(u)?.let { return "10^3/µl" }
        MILLION.matchEntire(u)?.let { return "10^6/µl" }
        if (CELLS.matches(u)) return "/µl"
        PER_LITRE.matchEntire(u)?.let { return "10^${it.groupValues[1]}/l" }
        perLitre(u)?.let { return it }
        return when {
            u in setOf("mm/hr", "mm/hour", "mm/1h", "mm/1hr") && ziel == "BSG" -> "mm/h"
            u.startsWith("mcg/") -> "µg/" + u.substring(4).replace("mcg", "µg")
            u.startsWith("ml/min/1.73") -> "ml/min/1.73m²"
            u == "meq/l" && ziel in setOf("Natrium", "Kalium") -> "mmol/l"      // one charge per ion: the same number
            u == "iu/l" && ziel in ENZYMES -> "U/l"                              // laboratories use both for the same enzyme unit
            u in setOf("seconds", "second", "secs") -> "sec"
            u in setOf("%oftotalhgb", "%oftotalhb", "%hb") && ziel == "HbA1c" -> "%"
            u in setOf("mmol/molhb", "mmol/molhgb") && ziel == "HbA1c (IFCC)" -> "mmol/mol"
            else -> null
        }
    }
    private val ENZYMES = setOf("GPT (ALT)", "GOT (AST)", "Gamma-GT", "Alkalische Phosphatase", "LDH", "Lipase", "Amylase", "Pankreas-Amylase", "Kreatinkinase (CK)")

    private const val SPREAD = 2.5

    /**
     * Could the printed range belong to this test? [known] and the printed one in the same unit; limits may differ by a factor of [SPREAD].
     * null: nothing to compare (no known numeric range of this kind).
     */
    fun plausible(printed: Ref, scale: Double, known: List<Pair<Ref, Double>>): Boolean? {
        fun near(a: Double, b: Double) = if (a <= 0 || b <= 0) null else a / b in (1 / SPREAD)..SPREAD
        val lo = printed.lo?.times(scale); val hi = printed.hi?.times(scale)
        val votes = known.mapNotNull { (k, f) ->
            val kh = k.hi?.times(f); val kl = k.lo?.times(f)
            val h = if (hi != null && kh != null) near(hi, kh) else null
            val l = if (lo != null && kl != null) near(lo, kl) else null
            // The upper limit decides, a low one is often 0; without a common upper limit the lower one
            when {
                h != null && l != null -> h && (l || hi!! - lo!! <= SPREAD * (kh!! - kl!!) && lo < kh && hi > kl)
                h != null -> h
                else -> l
            }
        }
        return if (votes.isEmpty()) null else votes.any { it }
    }
}
