package io.github.ibd_tools.ibdhealth

/**
 * Deterministic read-only German laboratory alias glossary (~250+ common catalog keys) mapping
 * German lab abbreviations and spelling variants (LADR/Limbach/Labor 28/MVZ nomenclature) to
 * standard English LOINC search concepts.
 *
 * Pure JVM, zero LLM, zero network, zero hardcoded LOINC codes.
 * Catalogue entries remain the only source of LOINC codes, and alias-expanded results always
 * require user confirmation in LOINC-Abgleich.
 */
data class GermanLabAlias(
    val canonicalConcept: String,
    val synonyms: List<String> = emptyList(),
    val specimen: String? = null,
)

object GermanLabAliases {
    // Format: keys (pipe-separated) \t canonicalConcept \t synonyms (semicolon-separated) \t specimen (optional)
    private const val ALIAS_TSV = """
# --- Blutbild & Differenzialblutbild ---
hb|hgb|hamoglobin|hämoglobin	Hemoglobin	Hämoglobin;Hgb	Bld
hkt|hk|hct|haematokrit	Hematocrit	Hämatokrit	Bld
leuko|leukos|wbc|leukozyten	Leukocytes	Leukozyten;White blood cells;WBC	Bld
ery|erys|rbc|erythrozyten	Erythrocytes	Erythrozyten;Red blood cells;RBC	Bld
thrombo|thrombos|plt|thrombozyten	Platelets	Thrombozyten;PLT;Thrombocytes	Bld
reti|retis|retikulozyten	Reticulocytes	Retikulozyten	Bld
mcv	Erythrocyte mean corpuscular volume	MCV;Mittleres korpuskuläres Volumen	Bld
mch|hbe	Erythrocyte mean corpuscular hemoglobin	MCH;HbE	Bld
mchc	Erythrocyte mean corpuscular hemoglobin concentration	MCHC	Bld
rdw|evb|erythrozytenverteilungsbreite	Erythrocyte distribution width	RDW;Erythrozytenverteilungsbreite	Bld
mpv	Platelet mean volume	MPV;Mittleres Thrombozytenvolumen	Bld
neut|neutro|neutrophile	Neutrophils	Neutrophile	Bld
seg|segmentkernige	Segmented neutrophils	Segmentkernige Neutrophile	Bld
stab|stabkernige	Band form neutrophils	Stabkernige Neutrophile	Bld
lymph|lympho|lymphozyten	Lymphocytes	Lymphozyten	Bld
mono|monos|monozyten	Monocytes	Monozyten	Bld
eos|eo|eosinophile	Eosinophils	Eosinophile	Bld
baso|basos|basophile	Basophils	Basophile	Bld
normo|nrbc|normoblasten	Nucleated erythrocytes	Normoblasten;NRBC	Bld
blasten|blasts	Blasts	Blasten	Bld
luc	Large unstained cells	LUC	Bld
ig|unreifegranulozyten	Immature granulocytes	Unreife Granulozyten	Bld

# --- Leber, Galle, Pankreas & Enzyme ---
gpt|alat|alt	Alanine aminotransferase	ALT;Alanin-Aminotransferase;Glutamat-Pyruvat-Transaminase	Ser/Plas
got|asat|ast	Aspartate aminotransferase	AST;Aspartat-Aminotransferase;Glutamat-Oxalacetat-Transaminase	Ser/Plas
ggt|gammagt|ygt	Gamma glutamyl transferase	Gamma-GT;Gamma-Glutamyltransferase	Ser/Plas
ap|alp|alkphosphatase	Alkaline phosphatase	ALP;Alkalische Phosphatase	Ser/Plas
gldh	Glutamate dehydrogenase	GLDH;Glutamatdehydrogenase	Ser/Plas
che|cholinesterase	Cholinesterase	Pseudocholinesterase	Ser/Plas
bili|biliges|bilitotal|bilirubingesamt	Bilirubin.total	Total bilirubin;Bilirubin gesamt	Ser/Plas
bilidir|bilirubindirekt	Bilirubin.direct	Direct bilirubin;Bilirubin direkt	Ser/Plas
biliind|bilirubinindirekt	Bilirubin.indirect	Indirect bilirubin;Bilirubin indirekt	Ser/Plas
ldh	Lactate dehydrogenase	Laktatdehydrogenase;LDH	Ser/Plas
ck|cpk|creatinkinase	Creatine kinase	Creatinkinase;CPK;Kreatinkinase	Ser/Plas
ckmb	Creatine kinase.MB	CK-MB;Creatinkinase MB	Ser/Plas
lip|lipase	Lipase	Lipase	Ser/Plas
amy|amylase|pamy|pankreasamylase	Amylase	Pankreasamylase;Amylase	Ser/Plas

# --- Niere, Elektrolyte, Proteine & Säure-Basen ---
krea|crea|kreatinin|creatinin	Creatinine	Kreatinin;Crea	Ser/Plas
egfr|gfr	Glomerular filtration rate	GFR;Glomeruläre Filtrationsrate	Ser/Plas
cystatinc|cysc	Cystatin C	Cystatin C	Ser/Plas
harns|harnsaeure|urate	Urate	Harnsäure;Uric acid	Ser/Plas
harnst|harnstoff|urea|bun	Urea nitrogen	Harnstoff;Urea	Ser/Plas
na|natrium	Sodium	Natrium	Ser/Plas
k|kalium	Potassium	Kalium	Ser/Plas
ca|calcium|kalzium	Calcium	Kalzium	Ser/Plas
caion|caionisiert	Calcium.ionized	Ionisiertes Calcium	Bld
mg|magnesium	Magnesium	Magnesium	Ser/Plas
cl|chlorid	Chloride	Chlorid	Ser/Plas
phos|phosphat|anorgphosphat	Phosphate	Phosphat anorganisch	Ser/Plas
bicarb|hco3|bikarbonat	Bicarbonate	Bikarbonat	Ser/Plas
laktat|lactat	Lactate	Laktat	Bld
osmo|osmolalitaet	Osmolality	Osmolalität	Ser/Plas
ammoniak|nh3	Ammonia	Ammoniak	Ser/Plas
alb|albumin	Albumin	Albumin	Ser/Plas
geseiw|tp|gesamteiweiss|eiweissgesamt	Protein	Gesamteiweiß;Total protein	Ser/Plas
prealb|praealb|praeaibumin	Transthyretin	Präalbumin;Prealbumin	Ser/Plas

# --- Elektrophorese & Spezifische Proteine ---
alpha1|alpha1globulin	Alpha 1 globulin	Alpha-1-Globulin	Ser/Plas
alpha2|alpha2globulin	Alpha 2 globulin	Alpha-2-Globulin	Ser/Plas
beta1|beta1globulin	Beta 1 globulin	Beta-1-Globulin	Ser/Plas
beta2|beta2globulin	Beta 2 globulin	Beta-2-Globulin	Ser/Plas
gamma|gammaglobulin	Gamma globulin	Gamma-Globulin	Ser/Plas
hapto|haptoglobin	Haptoglobin	Haptoglobin	Ser/Plas
coerulo|caeruloplasmin	Ceruloplasmin	Coeruloplasmin	Ser/Plas
a1at|alpha1antitrypsin	Alpha-1-Antitrypsin	Alpha-1-Antitrypsin	Ser/Plas
b2m|beta2mikroglobulin	Beta-2-Microglobulin	Beta-2-Mikroglobulin	Ser/Plas
flckappa|kappafreie	Kappa light chains.free	Freie Leichtketten Kappa	Ser/Plas
flclambda|lambdafreie	Lambda light chains.free	Freie Leichtketten Lambda	Ser/Plas

# --- Eisen, Anämie, Vitamine & Spurenelemente ---
ferr|ferritin	Ferritin	Serum ferritin	Ser/Plas
fe|eisen	Iron	Eisen	Ser/Plas
transf|transferrin	Transferrin	Transferrin	Ser/Plas
tfs|tsat|transfsaett|transferrinsaettigung	Iron saturation	Transferrin saturation;Transferrinsättigung	Ser/Plas
stfr	Transferrin receptor.soluble	Löslicher Transferrinrezeptor	Ser/Plas
ebk|tebk|tibc	Iron binding capacity	Totale Eisenbindungskapazität	Ser/Plas
holotc|holotranscobalamin	Transcobalamin II	Holotranscobalamin;Active vitamin B12	Ser/Plas
vitb12|b12|cobalamin	Cobalamin (Vitamin B12)	Vitamin B12;Cobalamin	Ser/Plas
fols|folsaeure|folat	Folate	Folsäure;Folic acid	Ser/Plas
vitd|25ohd|vitd3|25ohvitamind	25-hydroxyvitamin D3	Vitamin D;Calcidiol;25-OH-Vitamin D	Ser/Plas
125ohd|calcitriol	1,25-Dihydroxyvitamin D	Calcitriol	Ser/Plas
vitb1|thiamin	Thiamine	Vitamin B1	Bld
vitb6|pyridoxin	Pyridoxal phosphate	Vitamin B6	Ser/Plas
vitc|ascorbinsaeure	Ascorbate	Vitamin C	Ser/Plas
vita|retinol	Retinol	Vitamin A	Ser/Plas
vite|tocopherol	Alpha tocopherol	Vitamin E	Ser/Plas
zn|zink	Zinc	Zink	Ser/Plas
cu|kupfer	Copper	Kupfer	Ser/Plas
se|selen	Selenium	Selen	Ser/Plas
mmal|methylmalonsaeure	Methylmalonate	Methylmalonsäure	Ser/Plas
hcy|homocystein	Homocysteine	Homocystein	Ser/Plas

# --- Lipide, Stoffwechsel & Diabetes ---
chol|geschol|cholesterin|cholesteringesamt	Cholesterol	Cholesterin;Total cholesterol	Ser/Plas
hdl|hdlchol|hdlcholesterin	Cholesterol in HDL	HDL-Cholesterin;HDL	Ser/Plas
ldl|ldlchol|ldlcholesterin	Cholesterol in LDL	LDL-Cholesterin;LDL	Ser/Plas
vldl|vldlchol	Cholesterol in VLDL	VLDL-Cholesterin	Ser/Plas
trig|tg|triglyceride|triglyzeride	Triglyceride	Triglyceride;Triglyzeride	Ser/Plas
lpa|lipoproteina	Lipoprotein a	Lipoprotein (a)	Ser/Plas
apoa1	Apolipoprotein A-1	Apolipoprotein A1	Ser/Plas
apob	Apolipoprotein B	Apolipoprotein B	Ser/Plas
glu|glukose|glucose|bz|blutzucker	Glucose	Glukose;Blutzucker	Ser/Plas
hba1c	Hemoglobin A1c/Hemoglobin.total	Glycated hemoglobin;HbA1c	Bld
insulin	Insulin	Insulin	Ser/Plas
cpep|cpeptid	C peptide	C-Peptid	Ser/Plas
fructosamin	Fructosamine	Fruktosamin	Ser/Plas

# --- Gerinnung ---
quick|tpz	Prothrombin time (PT) actual/Normal	Quick-Wert	Ser/Plas
inr	International normalized ratio	Coagulation;INR;Prothrombin time INR	Ser/Plas
aptt|ptt	Activated partial thromboplastin time	aPTT;Aktivierte partielle Thromboplastinzeit	Ser/Plas
tz|thrombinzeit	Thrombin time	Thrombinzeit	Ser/Plas
fib|fibrinogen	Fibrinogen	Fibrinogen	Ser/Plas
ddimer|ddimere	Fibrin D-dimer	D-Dimer;D-Dimere	Ser/Plas
at3|atiii|antithrombin	Antithrombin	Antithrombin III	Ser/Plas
prots|proteins	Protein S	Protein S	Ser/Plas
protc|proteinc	Protein C	Protein C	Ser/Plas
vwf	von Willebrand factor	von Willebrand Faktor	Ser/Plas
f2|faktor2|faktorii	Coagulation factor II	Faktor II	Ser/Plas
f5|faktor5|faktorv	Coagulation factor V	Faktor V	Ser/Plas
f7|faktor7|faktorvii	Coagulation factor VII	Faktor VII	Ser/Plas
f8|faktor8|faktorviii	Coagulation factor VIII	Faktor VIII	Ser/Plas
f9|faktor9|faktorix	Coagulation factor IX	Faktor IX	Ser/Plas
f10|faktor10|faktorx	Coagulation factor X	Faktor X	Ser/Plas
f11|faktor11|faktorxi	Coagulation factor XI	Faktor XI	Ser/Plas
f12|faktor12|faktorxii	Coagulation factor XII	Faktor XII	Ser/Plas
f13|faktor13|faktorxiii	Coagulation factor XIII	Faktor XIII	Ser/Plas

# --- Schilddrüse, Endokrinologie & Hormone ---
tsh|tshbasal	Thyrotropin	TSH;Thyreotropin;Thyroid stimulating hormone	Ser/Plas
ft3	Triiodothyronine.free	Free T3;Freies Trijodthyronin	Ser/Plas
ft4	Thyroxine.free	Free T4;Freies Thyroxin	Ser/Plas
tt3|t3	Triiodothyronine	T3;Trijodthyronin	Ser/Plas
tt4|t4	Thyroxine	T4;Thyroxin	Ser/Plas
tpo|mak|tpoak|antitpo	Thyroperoxidase Ab	Anti-TPO;MAK;TPO-Antikörper	Ser/Plas
trak	Thyrotropin receptor Ab	TRAK;TSH receptor antibodies	Ser/Plas
tgak|tak|antitg	Thyroglobulin Ab	Anti-Tg;TAK	Ser/Plas
thyreoglobulin	Thyroglobulin	Thyreoglobulin	Ser/Plas
calcitonin|kalzitonin	Calcitonin	Calcitonin	Ser/Plas
pth|parathormon	Parathyrin.intact	Parathormon intakt	Ser/Plas
cortisol|kortisol	Cortisol	Cortisol	Ser/Plas
acth	Corticotropin	ACTH	Ser/Plas
dheas	Dehydroepiandrosterone sulfate	DHEA-S	Ser/Plas
testo|testosteron	Testosterone	Testosteron	Ser/Plas
ftesto	Testosterone.free	Freies Testosteron	Ser/Plas
shbg	Sex hormone binding globulin	SHBG	Ser/Plas
oestradiol|estradiol|e2	Estradiol	Östradiol;Estradiol	Ser/Plas
progesteron	Progesterone	Progesteron	Ser/Plas
fsh	Follitropin	FSH	Ser/Plas
lh	Lutropin	LH	Ser/Plas
prolaktin|prl	Prolactin	Prolaktin	Ser/Plas
igf1	Insulin-like growth factor-I	IGF-1	Ser/Plas
sth|hgh	Somatotropin	HGH;Wachstumshormon	Ser/Plas
renin	Renin	Renin	Ser/Plas
aldosteron	Aldosterone	Aldosteron	Ser/Plas
psa	Prostate specific Ag	PSA;Prostataspezifisches Antigen	Ser/Plas
fpsa	Prostate specific Ag.free	Freies PSA	Ser/Plas
bhcg|hcg	Choriogonadotropin	Beta-HCG;HCG	Ser/Plas

# --- Herz / Kardiale Marker ---
bnp	Natriuretic peptide B	BNP	Ser/Plas
ntprobnp	Natriuretic peptide.B prohormone N-Terminal	NT-proBNP	Ser/Plas
trop|tropt|hstnt	Troponin T.cardiac	Troponin T;hs-Troponin T	Ser/Plas
tropi|hstni	Troponin I.cardiac	Troponin I;hs-Troponin I	Ser/Plas
myo|myoglobin	Myoglobin	Myoglobin	Ser/Plas

# --- Entzündung, CED, Stuhl & Urin ---
crp|hscrp	C reactive protein	C-reaktives Protein;CRP	Ser/Plas
bsg|esr	Erythrocyte sedimentation rate	ESR;Blutsenkungsgeschwindigkeit;Blutsenkung	Bld
pct|procalcitonin	Procalcitonin	Procalcitonin;PCT	Ser/Plas
il6|interleukin6	Interleukin 6	IL-6	Ser/Plas
saa	Serum amyloid A	SAA	Ser/Plas
calpro|calprotectin	Calprotectin	Calprotectin im Stuhl;Fecal calprotectin	Stool
ifobt|fobt|hbimstuhl	Hemoglobin	Fecal occult blood;Okkultes Blut im Stuhl;Immunological fecal occult blood test	Stool
pankreaselastase|elastase	Pancreatic elastase 1	Pankreaselastase im Stuhl	Stool
lactoferrin	Lactoferrin	Lactoferrin im Stuhl	Stool
alpha1atstuhl	Alpha-1-Antitrypsin	Alpha-1-Antitrypsin im Stuhl	Stool
ualb|mikroalbumin	Albumin	Mikroalbumin im Urin	Urine
uacr	Albumin/Creatinine	Albumin-Kreatinin-Quotient	Urine
ukrea	Creatinine	Kreatinin im Urin	Urine
uprot|ueiweiss	Protein	Eiweiß im Urin	Urine
upcr	Protein/Creatinine	Protein-Kreatinin-Quotient	Urine
uph	pH	Urin pH	Urine
uleuko	Leukocytes	Leukozyten im Urin	Urine
uery	Erythrocytes	Erythrozyten im Urin	Urine
unitrit	Nitrite	Nitrit im Urin	Urine
uglu	Glucose	Glukose im Urin	Urine
uket	Ketones	Ketone im Urin	Urine

# --- Immunologie, Autoantikörper & Rheuma ---
ige	IgE	Immunglobulin E;Immunoglobulin E	Ser/Plas
iga	IgA	Immunglobulin A;Immunoglobulin A	Ser/Plas
igg	IgG	Immunglobulin G;Immunoglobulin G	Ser/Plas
igm	IgM	Immunglobulin M;Immunoglobulin M	Ser/Plas
igg4	IgG subclass 4	IgG4	Ser/Plas
c3	Complement C3	Komplement C3	Ser/Plas
c4	Complement C4	Komplement C4	Ser/Plas
ch50	Complement total hemolytic	CH50	Ser/Plas
ana	Nuclear Ab	Antinukleäre Antikörper;Antinuclear antibodies	Ser/Plas
dsdna	DNA double strand Ab	dsDNA-Antikörper;Anti-dsDNA	Ser/Plas
panca|mpoak	Myeloperoxidase Ab	p-ANCA;MPO-ANCA	Ser/Plas
canca|pr3ak	Proteinase 3 Ab	c-ANCA;PR3-ANCA	Ser/Plas
asca	Saccharomyces cerevisiae Ab	Anti-Saccharomyces-cerevisiae-Antikörper;ASCA	Ser/Plas
rf|rheumafaktor	Rheumatoid factor	Rheumafaktor	Ser/Plas
ccp|anticcp	Cyclic citrullinated peptide Ab	Anti-CCP;CCP-Antikörper	Ser/Plas
ttgiga	Tissue transglutaminase Ab.IgA	tTG-IgA;Transglutaminase-IgA	Ser/Plas
ttgigg	Tissue transglutaminase Ab.IgG	tTG-IgG;Transglutaminase-IgG	Ser/Plas
hlab27	HLA-B27	HLA-B27	Bld
ace	Angiotensin converting enzyme	ACE	Ser/Plas
sil2r	Interleukin 2 receptor soluble	Löslicher IL-2-Rezeptor	Ser/Plas
tryptase	Tryptase	Tryptase	Ser/Plas

# --- Infektserologie, Pharmakogenetik & CED-Medikamente ---
ebna1	Epstein Barr virus nuclear 1 Ab.IgG	EBV EBNA-1 IgG	Ser/Plas
ebvvca|vca	Epstein Barr virus capsid Ab	EBV VCA;Viral capsid antigen	Ser/Plas
cmvigg	Cytomegalovirus Ab.IgG	CMV IgG	Ser/Plas
cmvigm	Cytomegalovirus Ab.IgM	CMV IgM	Ser/Plas
vzvigg	Varicella zoster virus Ab.IgG	VZV IgG	Ser/Plas
hbsag	Hepatitis B virus surface Ag	HBsAg	Ser/Plas
antihbs	Hepatitis B virus surface Ab	Anti-HBs	Ser/Plas
antihbc	Hepatitis B virus core Ab	Anti-HBc	Ser/Plas
antihcv	Hepatitis C virus Ab	Anti-HCV	Ser/Plas
havigg	Hepatitis A virus Ab.IgG	Anti-HAV IgG	Ser/Plas
hiv	HIV 1+2 Ag+Ab	HIV-Screening	Ser/Plas
igratb1|igratb2|quantiferon	Mycobacterium tuberculosis stimulated gamma interferon	QuantiFERON TB	Bld
borreliaigg	Borrelia burgdorferi Ab.IgG	Borrelien IgG	Ser/Plas
borreliaigm	Borrelia burgdorferi Ab.IgM	Borrelien IgM	Ser/Plas
aslo|asl	Streptolysin O Ab	Antistreptolysin	Ser/Plas
hpylori	Helicobacter pylori Ag	Helicobacter pylori im Stuhl	Stool
cdiff	Clostridioides difficile	Clostridium difficile	Stool
tpmt	Thiopurine methyltransferase	Thiopurin-Methyltransferase;TPMT	Bld
adalimumab	Adalimumab	Adalimumab Talspiegel	Ser/Plas
infliximab	Infliximab	Infliximab Talspiegel	Ser/Plas
vedolizumab	Vedolizumab	Vedolizumab Talspiegel	Ser/Plas
ustekinumab	Ustekinumab	Ustekinumab Talspiegel	Ser/Plas
tacro|tacrolimus	Tacrolimus	Tacrolimus	Bld
cyclosporin|ciclosporin	Cyclosporine	Ciclosporin	Bld
mtx|methotrexat	Methotrexate	Methotrexat	Ser/Plas

# --- Tumormarker ---
cea	Carcinoembryonic Ag	CEA	Ser/Plas
afp	Alpha-1-Fetoprotein	AFP	Ser/Plas
ca199	Cancer Ag 19-9	CA 19-9	Ser/Plas
ca125	Cancer Ag 125	CA 125	Ser/Plas
ca153	Cancer Ag 15-3	CA 15-3	Ser/Plas
ca724	Cancer Ag 72-4	CA 72-4	Ser/Plas
nse	Enolase.neuron specific	NSE	Ser/Plas
cyfra211	Cytokeratin 19 fragment	CYFRA 21-1	Ser/Plas
s100	S100 calcium binding protein B	S-100	Ser/Plas
chromogranina|cga	Chromogranin A	Chromogranin A	Ser/Plas
"""

    internal val aliases: Map<String, GermanLabAlias> by lazy {
        val map = LinkedHashMap<String, GermanLabAlias>()
        for (rawLine in ALIAS_TSV.lineSequence()) {
            val line = rawLine.trim()
            if (line.isEmpty() || line.startsWith("#")) continue
            val cols = line.split('\t')
            if (cols.size < 2) continue
            val keys = cols[0].split('|').map { it.trim() }.filter { it.isNotEmpty() }
            val canonical = cols[1].trim()
            val synonyms = cols.getOrNull(2)?.split(';')?.map { it.trim() }?.filter { it.isNotEmpty() }.orEmpty()
            val specimen = cols.getOrNull(3)?.trim()?.takeIf { it.isNotEmpty() }
            val value = GermanLabAlias(canonical, synonyms, specimen)
            for (k in keys) {
                val norm = LoincCatalog.fold(k).filter(Char::isLetterOrDigit)
                if (norm.isNotEmpty()) map[norm] = value
            }
        }
        map
    }

    private fun specimenTags(raw: String): Set<String> {
        val folded = LoincCatalog.fold(raw).substringBefore('^')
        val tokens = folded.split('/', '+', ' ', '-', '.', ',', '(', ')').filter { it.isNotEmpty() }
        val out = LinkedHashSet<String>()
        for (tok in tokens) when (tok) {
            "ser", "serum", "plas", "plasma", "ppp", "serplas" -> out += "ser/plas"
            "bld", "bldv", "blda", "bldc", "bldmv", "blood", "wb", "blut", "vollblut" -> out += "bld"
            "urine", "ur", "urin" -> out += "urine"
            "stool", "stuhl", "feces", "faeces" -> out += "stool"
            "csf", "liquor" -> out += "csf"
        }
        return out
    }

    fun lookup(label: String): GermanLabAlias? {
        val key = LoincCatalog.fold(label).filter(Char::isLetterOrDigit)
        if (key.isEmpty()) return null
        return aliases[key]
    }

    fun specimenMatches(aliasSpecimen: String, entrySystem: String): Boolean {
        val expected = specimenTags(aliasSpecimen)
        if (expected.isEmpty()) return true
        val actual = specimenTags(entrySystem)
        return actual.any { it in expected }
    }

    fun suggest(
        label: String,
        unit: String,
        catalog: List<CatalogEntry>,
        max: Int = 5,
    ): List<Suggestion> {
        val entry = lookup(label) ?: return emptyList()
        if (max <= 0 || catalog.isEmpty()) return emptyList()
        val scoped = entry.specimen?.let { spec ->
            catalog.filter { specimenMatches(spec, it.system) }.takeIf { it.isNotEmpty() }
        } ?: catalog
        val terms = (listOf(entry.canonicalConcept) + entry.synonyms).distinct()
        val bestByCode = LinkedHashMap<String, Suggestion>()
        fun collect(targetCatalog: List<CatalogEntry>) {
            for (term in terms) {
                for (s in LoincCatalog.suggest(term, unit, targetCatalog, max = max)) {
                    val prev = bestByCode[s.code]
                    if (prev == null || s.score > prev.score) bestByCode[s.code] = s
                }
            }
        }
        collect(scoped)
        if (bestByCode.isEmpty() && scoped !== catalog) collect(catalog)
        return bestByCode.values
            .sortedWith(compareByDescending<Suggestion> { it.score }.thenBy { it.code })
            .take(max)
    }
}
