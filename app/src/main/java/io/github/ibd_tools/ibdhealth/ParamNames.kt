package io.github.ibd_tools.ibdhealth

import java.util.Locale

/**
 * English (UK) display names of the built-in parameters. The German name stays the stored one: Health Connect, backups, packages,
 * hide keys and all rules depend on it, so [label] is for display only and never for keys, matching or storage.
 * Checked against LONG_COMMON_NAME in loinc.csv; names the user entered are not in the table and stay as they are.
 */
object ParamNames {
    private val ENGLISH: Map<String, String> = """
25-OH-Vitamin D=25-OH vitamin D
6-MMP=6-MMP
6-TGN=6-TGN
ANA (HEp-2)=ANA (HEp-2)
ANCA (Suchtest)=ANCA (screening test)
ASCA-IgA-Titer=ASCA IgA titre
ASCA-IgG-Titer=ASCA IgG titre
Adalimumab-Spiegel=Adalimumab level
Albumin=Albumin
Alkalische Phosphatase=Alkaline phosphatase
Amylase=Amylase
Anteil Normoblasten=Normoblasts (%)
Anteil makrozytärer Erythrozyten=Macrocytic erythrocytes (%)
Anteil mikrozytärer Erythrozyten=Microcytic erythrocytes (%)
Anti-Adalimumab-AK=Anti-adalimumab antibodies
Anti-Golimumab-AK=Anti-golimumab antibodies
Anti-HBc=Anti-HBc
Anti-HBs=Anti-HBs
Anti-HCV=Anti-HCV
Anti-Infliximab-AK=Anti-infliximab antibodies
Anti-MPO=Anti-MPO
Anti-Ustekinumab-AK=Anti-ustekinumab antibodies
Anti-Vedolizumab-AK=Anti-vedolizumab antibodies
Anzahl Normoblasten=Normoblasts (absolute)
BSG=ESR
Basophile Anteil=Basophils (%)
Basophile absolut=Basophils (absolute)
Bilirubin=Bilirubin
Bilirubin (molar)=Bilirubin (molar)
CMV-IgG=CMV IgG
CMV-IgM=CMV IgM
CRP=CRP
Calcium=Calcium
Calcium korrigiert=Calcium (corrected)
Calprotectin=Calprotectin
Certolizumab-Spiegel=Certolizumab level
Cholesterin gesamt=Total cholesterol
Cholinesterase=Cholinesterase
EBV-Capsid (VCA) IgG-Ak (CLIA)=EBV capsid (VCA) IgG (CLIA)
EBV-Capsid (VCA) IgM-Ak (CLIA)=EBV capsid (VCA) IgM (CLIA)
EBV-DNA=EBV DNA
EBV-Nukleus (EBNA-1) IgG-Ak (CLIA)=EBV nuclear antigen (EBNA-1) IgG (CLIA)
Eisen=Iron
Eisen (molar)=Iron (molar)
Elektrophorese-Albumin=Electrophoresis: albumin (%)
Elektrophorese-Albumin absolut=Electrophoresis: albumin (absolute)
Elektrophorese-alpha-1-Globulin=Electrophoresis: alpha-1 globulin (%)
Elektrophorese-alpha-1-Globulin absolut=Electrophoresis: alpha-1 globulin (absolute)
Elektrophorese-alpha-2-Globulin=Electrophoresis: alpha-2 globulin (%)
Elektrophorese-alpha-2-Globulin absolut=Electrophoresis: alpha-2 globulin (absolute)
Elektrophorese-beta-1-Globulin=Electrophoresis: beta-1 globulin (%)
Elektrophorese-beta-1-Globulin absolut=Electrophoresis: beta-1 globulin (absolute)
Elektrophorese-beta-2-Globulin=Electrophoresis: beta-2 globulin (%)
Elektrophorese-beta-2-Globulin absolut=Electrophoresis: beta-2 globulin (absolute)
Elektrophorese-gamma-Globulin=Electrophoresis: gamma globulin (%)
Elektrophorese-gamma-Globulin absolut=Electrophoresis: gamma globulin (absolute)
Eosinophile Anteil=Eosinophils (%)
Eosinophile absolut=Eosinophils (absolute)
Erythrozyten=Erythrocytes
Erythrozytenverteilungsbreite=Red cell distribution width (RDW)
FT3=Free T3
FT4=Free T4
Ferritin=Ferritin
Folsäure=Folate
GOT (AST)=AST (GOT)
GPT (ALT)=ALT (GPT)
Gamma-GT=Gamma-GT
Gesamteiweiß=Total protein
Glukose=Glucose
Golimumab-Spiegel=Golimumab level
Guselkumab-Spiegel=Guselkumab level
HAV-IgG=HAV IgG
HAV-IgM=HAV IgM
HBe-Ag=HBeAg
HBs-Ag=HBsAg
HDL-Cholesterin=HDL cholesterol
HEV-IgG=HEV IgG
HEV-IgM=HEV IgM
HFE C282Y=HFE C282Y
HFE H63D=HFE H63D
HIV-Ag/AK=HIV antigen/antibodies
HLA-DQA1=HLA-DQA1
HLA-DQA1*05=HLA-DQA1*05
HLA-DQB1=HLA-DQB1
HLA-DRB1=HLA-DRB1
HLA-DRB1*01:03=HLA-DRB1*01:03
Harnstoff=Urea
Harnsäure=Uric acid
HbA1c=HbA1c
HbA1c (IFCC)=HbA1c (IFCC)
Holo-Transcobalamin=Holotranscobalamin
Hämatokrit=Haematocrit
Hämoglobin=Haemoglobin
Hämoglobin im Stuhl (iFOBT)=Haemoglobin in stool (FIT)
IGRA (Quantiferon)=IGRA (QuantiFERON)
IGRA TB1 [ESAT-6, CFP-10]=IGRA TB1 [ESAT-6, CFP-10]
IGRA TB2 [ESAT-6, CFP-10]=IGRA TB2 [ESAT-6, CFP-10]
INR=INR
IgA=IgA
IgE=IgE
IgG=IgG
IgM=IgM
Infliximab-Spiegel=Infliximab level
Kalium=Potassium
Kreatinin=Creatinine
Kreatinin (molar)=Creatinine (molar)
Kreatinkinase (CK)=Creatine kinase (CK)
LDH=LDH
LDL-Cholesterin=LDL cholesterol
LDL/HDL-Quotient=LDL/HDL ratio
LMR=LMR
Leukozyten=Leucocytes
Lipase=Lipase
Lymphozyten Anteil=Lymphocytes (%)
Lymphozyten absolut=Lymphocytes (absolute)
MCH=MCH
MCHC=MCHC
MCV=MCV
MPV=MPV
Masern-IgG=Measles IgG
Mirikizumab-Spiegel=Mirikizumab level
Monozyten Anteil=Monocytes (%)
Monozyten absolut=Monocytes (absolute)
NLR=NLR
Natrium=Sodium
Neutrophile Anteil=Neutrophils (%)
Neutrophile absolut=Neutrophils (absolute)
Non-HDL-Cholesterin=Non-HDL cholesterol
PLR=PLR
PSA=PSA
Pankreas-Amylase=Pancreatic amylase
Phosphat=Phosphate
Plättchenkrit=Plateletcrit
Prothrombinzeit=Prothrombin time
Quick=Prothrombin activity (Quick)
Retikulozyten=Reticulocytes
Retikulozyten-Produktionsindex=Reticulocyte production index
Rheumafaktor=Rheumatoid factor
Risankizumab-Spiegel=Risankizumab level
TDM-Kontext=TDM context
TPMT-Aktivität=TPMT activity
TPMT-Genotyp=TPMT genotype
TSH=TSH
Thrombozyten=Platelets
Transferrin=Transferrin
Transferrinsättigung=Transferrin saturation
Treponema-pallidum-Ak=Treponema pallidum antibodies
Triglyceride=Triglycerides
Unreife Granulozyten absolut=Immature granulocytes (absolute)
Ustekinumab-Spiegel=Ustekinumab level
VZV-IgG=VZV IgG
Vedolizumab-Spiegel=Vedolizumab level
Vitamin B12=Vitamin B12
aPTT=aPTT
eGFR=eGFR
mittlere Blutglukose=Mean blood glucose
p-ANCA (IF)=p-ANCA (IF)
sTFR=sTfR
sTFR/log(Ferritin)=sTfR/log(ferritin)
""".trim().lines().associate { it.substringBefore('=') to it.substringAfter('=') }

    /** Categories of [Presets.CATEGORY_ORDER]. As with the names, the German one is stored. */
    private val CATEGORIES: Map<String, String> = """
Entzündung=Inflammation
Blutbild=Blood count
Differentialblutbild=White cell differential
Eisenstoffwechsel=Iron metabolism
Vitamine=Vitamins
Elektrolyte=Electrolytes
Niere=Kidney
Leber=Liver
Pankreas=Pancreas
Eiweiß/Elektrophorese=Protein/electrophoresis
Immunglobuline=Immunoglobulins
Gerinnung=Coagulation
Glukosestoffwechsel=Glucose metabolism
Lipide=Lipids
Schilddrüse=Thyroid
TDM=TDM
Autoimmun/IBD-Serologie=Autoimmune/IBD serology
Infektionsserologie=Infection serology
Tumormarker=Tumour markers
Enzyme (sonstige)=Enzymes (other)
Genetik=Genetics
Pharmakogenetik=Pharmacogenetics
""".trim().lines().associate { it.substringBefore('=') to it.substringAfter('=') }

    private const val COMPUTED = " (berechnet)"

    fun english(stored: String): String? = ENGLISH[stored]
        ?: if (stored.endsWith(COMPUTED)) ENGLISH[stored.removeSuffix(COMPUTED)]?.let { "$it (calculated)" } else null

    /** Resources are German for German and English for every other language; the same rule applies here. */
    fun label(stored: String, locale: Locale = Locale.getDefault()): String =
        if (locale.language == "de") stored else english(stored.trim()) ?: stored

    /** Display name of a category; own ones of the user stay as they are. */
    fun category(stored: String, locale: Locale = Locale.getDefault()): String =
        if (locale.language == "de") stored else CATEGORIES[stored.trim()] ?: stored

    /** Stored form of what stands in the input field: “a;b” with known English names turned back into the German ones. */
    fun storedCategories(typed: String): String = typed.split(';').map { it.trim() }.filter { it.isNotEmpty() }
        .joinToString(";") { t -> CATEGORIES.entries.firstOrNull { it.value.equals(t, ignoreCase = true) }?.key ?: t }

    /** Search in the German as well as the English name, whatever language is shown; US spelling finds the UK name. */
    fun matches(stored: String, query: String): Boolean {
        val q = query.trim()
        if (stored.contains(q, ignoreCase = true)) return true
        val en = english(stored) ?: return false
        return en.contains(q, ignoreCase = true) || q.length > 2 && us(q) in us(en)
    }

    private fun us(s: String) = s.lowercase(Locale.ROOT).replace("haem", "hem").replace("leuco", "leuko").replace("titre", "titer")

    /** Order of a list as it is read, not as it is stored. */
    fun sorted(names: Collection<String>): List<String> = names.sortedBy { label(it).lowercase() }
}

fun List<LabSeries>.byLabel(): List<LabSeries> = sortedBy { displayName(it).lowercase() }
