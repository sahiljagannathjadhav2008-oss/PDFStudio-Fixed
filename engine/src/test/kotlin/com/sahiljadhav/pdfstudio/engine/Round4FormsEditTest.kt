package com.sahiljadhav.pdfstudio.engine

import com.sahiljadhav.pdfstudio.engine.core.CancellationToken
import com.sahiljadhav.pdfstudio.engine.core.ProgressSink
import com.sahiljadhav.pdfstudio.engine.features.EditOp
import com.sahiljadhav.pdfstudio.engine.features.EditOperations
import com.sahiljadhav.pdfstudio.engine.features.FormOperations
import com.sahiljadhav.pdfstudio.engine.features.MarkupKind
import com.sahiljadhav.pdfstudio.engine.features.NRect
import com.tom_roush.pdfbox.cos.COSDictionary
import com.tom_roush.pdfbox.cos.COSName
import com.tom_roush.pdfbox.pdmodel.PDDocument
import com.tom_roush.pdfbox.pdmodel.PDPage
import com.tom_roush.pdfbox.pdmodel.PDPageContentStream
import com.tom_roush.pdfbox.pdmodel.PDResources
import com.tom_roush.pdfbox.pdmodel.common.PDRectangle
import com.tom_roush.pdfbox.pdmodel.font.PDType1Font
import com.tom_roush.pdfbox.pdmodel.interactive.annotation.PDAnnotationTextMarkup
import com.tom_roush.pdfbox.pdmodel.interactive.annotation.PDAnnotationWidget
import com.tom_roush.pdfbox.pdmodel.interactive.annotation.PDAppearanceDictionary
import com.tom_roush.pdfbox.pdmodel.interactive.annotation.PDAppearanceEntry
import com.tom_roush.pdfbox.pdmodel.interactive.annotation.PDAppearanceStream
import com.tom_roush.pdfbox.pdmodel.interactive.form.PDAcroForm
import com.tom_roush.pdfbox.pdmodel.interactive.form.PDCheckBox
import com.tom_roush.pdfbox.pdmodel.interactive.form.PDComboBox
import com.tom_roush.pdfbox.pdmodel.interactive.form.PDField
import com.tom_roush.pdfbox.pdmodel.interactive.form.PDListBox
import com.tom_roush.pdfbox.pdmodel.interactive.form.PDRadioButton
import com.tom_roush.pdfbox.pdmodel.interactive.form.PDTextField
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Assert.fail
import org.junit.Before
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import java.io.File

abstract class Round4FormsEditTest {
    @get:Rule val tmp = TemporaryFolder()
    protected lateinit var env: Env
    private lateinit var out: File
    private lateinit var forms: FormOperations
    private lateinit var edits: EditOperations
    private val p = ProgressSink.NONE
    private val c = CancellationToken.NONE

    @Before fun setUp() {
        env = TestEnv.create(tmp.newFolder("root"))
        out = tmp.newFolder("out")
        forms = FormOperations(env.scratch, env.validator, TestFonts.provider)
        edits = EditOperations(env.scratch, env.validator, TestFonts.provider, TestImageCodec(), null)
    }

    private fun onOff(doc: PDDocument, on: String, w: Float, h: Float): PDAppearanceDictionary {
        val d = COSDictionary()
        for (n in listOf(on, "Off")) {
            val st = PDAppearanceStream(doc)
            st.bBox = PDRectangle(w, h)
            st.resources = PDResources()
            if (n != "Off") PDPageContentStream(doc, st).use { cs -> cs.moveTo(2f, 2f); cs.lineTo(w - 2, h - 2); cs.moveTo(2f, h - 2); cs.lineTo(w - 2, 2f); cs.stroke() }
            d.setItem(COSName.getPDFName(n), st)
        }
        val ap = PDAppearanceDictionary()
        ap.setNormalAppearance(PDAppearanceEntry(d))
        return ap
    }

    protected fun makeForm(): File {
        val f = File(tmp.root, "form.pdf")
        PDDocument().use { doc ->
            val page = PDPage(PDRectangle.A4); doc.addPage(page)
            val form = PDAcroForm(doc); doc.documentCatalog.acroForm = form
            val res = PDResources(); res.put(COSName.getPDFName("Helv"), PDType1Font.HELVETICA)
            form.defaultResources = res; form.defaultAppearance = "/Helv 0 Tf 0 g"
            fun place(w: PDAnnotationWidget, x: Float, y: Float, wd: Float, h: Float) { w.rectangle = PDRectangle(x, y, wd, h); w.page = page; w.isPrinted = true; page.annotations.add(w) }
            val name = PDTextField(form); name.partialName = "name"; name.defaultAppearance = "/Helv 12 Tf 0 g"; form.fields.add(name); place(name.widgets[0], 50f, 750f, 250f, 22f)
            val addr = PDTextField(form); addr.partialName = "address"; addr.isMultiline = true; addr.defaultAppearance = "/Helv 11 Tf 0 g"; form.fields.add(addr); place(addr.widgets[0], 50f, 650f, 250f, 70f)
            val agree = PDCheckBox(form); agree.partialName = "agree"; form.fields.add(agree)
            agree.widgets[0].appearance = onOff(doc, "Yes", 14f, 14f); place(agree.widgets[0], 50f, 610f, 14f, 14f); agree.setValue("Off")
            val color = PDRadioButton(form); color.partialName = "color"; form.fields.add(color)
            val ws = listOf("red", "green", "blue").mapIndexed { i, n -> PDAnnotationWidget().also { w -> w.appearance = onOff(doc, n, 14f, 14f); place(w, 50f + i * 40f, 570f, 14f, 14f) } }
            color.widgets = ws
            color.exportValues = listOf("red", "green", "blue")
            val state = PDComboBox(form); state.partialName = "state"; state.options = listOf("Maharashtra", "Goa", "Gujarat"); state.defaultAppearance = "/Helv 12 Tf 0 g"; form.fields.add(state); place(state.widgets[0], 50f, 520f, 200f, 22f)
            val lang = PDListBox(form); lang.partialName = "lang"; lang.options = listOf("Marathi", "Hindi", "English"); lang.defaultAppearance = "/Helv 11 Tf 0 g"; form.fields.add(lang); place(lang.widgets[0], 50f, 420f, 200f, 70f)
            doc.save(f)
        }
        return f
    }

    @Test fun scanFindsEveryFieldTypeWithOptions() {
        val s = forms.scan(makeForm(), null)
        val byName = s.fields.associateBy { it.name }
        assertEquals(setOf("name", "address", "agree", "color", "state", "lang"), byName.keys)
        assertEquals("text", byName["name"]!!.type)
        assertTrue(byName["address"]!!.multiline)
        assertEquals("checkbox", byName["agree"]!!.type)
        assertEquals("radio", byName["color"]!!.type)
        assertEquals(listOf("Maharashtra", "Goa", "Gujarat"), byName["state"]!!.options)
        assertEquals("list", byName["lang"]!!.type)
        assertEquals(0, byName["name"]!!.pageIndex)
    }

    @Test fun fillKeepsFormEditableAndValuesRoundTrip() {
        val r = forms.fill(makeForm(), null, mapOf("name" to "Priya Patil", "address" to "Pune\nMaharashtra", "agree" to "true", "color" to "green", "state" to "Goa", "lang" to "Hindi"), false, out, "f", p, c)
        val f = r.outputs.single().file
        val v = forms.scan(f, null).fields.associate { it.name to it.value }
        assertEquals("Priya Patil", v["name"])
        assertEquals("Pune\nMaharashtra", v["address"])
        assertEquals("Yes", v["agree"])
        assertEquals("green", v["color"])
        assertEquals("Goa", v["state"])
        assertEquals("Hindi", v["lang"])
    }

    @Test fun marathiValueIsStoredAndFlattenedAsRealEmbeddedText() {
        val r = forms.fill(makeForm(), null, mapOf("name" to "सुनील पाटील"), true, out, "f", p, c)
        val f = r.outputs.single().file
        assertTrue("flatten must remove the fields", forms.scan(f, null).fields.isEmpty())
        val t = TestPdfs.pageText(f, 1)
        assertTrue("flattened Devanagari must remain extractable text: '$t'", t.any { it in '\u0900'..'\u097F' })
        // the font now lives inside the flattened form XObject: it must be embedded and carry ToUnicode
        PDDocument.load(f).use { doc ->
            val res = doc.getPage(0).resources
            val fonts = res.xObjectNames.mapNotNull { res.getXObject(it) as? com.tom_roush.pdfbox.pdmodel.graphics.form.PDFormXObject }
                .flatMap { x -> x.resources?.fontNames?.map { n -> x.resources.getFont(n) } ?: emptyList() }
            assertTrue(fonts.any { it.isEmbedded && it.cosObject.containsKey(COSName.TO_UNICODE) })
        }
    }

    @Test fun invalidChoicesAndUnknownFieldsAreRejectedWithoutOutput() {
        for (bad in listOf(mapOf("color" to "purple"), mapOf("state" to "Atlantis"), mapOf("nope" to "x"))) {
            try { forms.fill(makeForm(), null, bad, false, out, "f", p, c); fail("expected rejection for $bad") } catch (e: IllegalArgumentException) {}
        }
        assertTrue(out.listFiles()!!.isEmpty())
    }

    @Test fun pdfWithoutFormsIsReportedHonestly() {
        val s = forms.scan(TestPdfs.english(tmp.root, "p.pdf", 1, "P"), null)
        assertTrue(s.fields.isEmpty())
        assertTrue(s.notes.single().contains("no fillable"))
    }

    // ---------------------------------------------------------------- editing

    @Test fun addedTextIncludesDevanagariAndStaysSelectable() {
        val src = TestPdfs.english(tmp.root, "s.pdf", 2, "S")
        val f = edits.apply(src, listOf(EditOp.Text(1, 0.1f, 0.2f, "Approved\nमंजूर आहे", 16f)), 150f, out, "e", p, c).outputs.single().file
        assertFalse(TestPdfs.pageText(f, 1).contains("Approved"))
        val t = TestPdfs.pageText(f, 2)
        assertTrue(t.contains("Approved") && t.any { it in '\u0900'..'\u097F' } && t.contains("S-P2"))
        assertTrue(TestPdfs.fontFacts(f, 1).any { it.embedded && it.hasToUnicode })
    }

    @Test fun markupBecomesRealAnnotationsWithAppearance() {
        val src = TestPdfs.english(tmp.root, "s.pdf", 1, "S")
        val f = edits.apply(src, listOf(
            EditOp.Markup(0, MarkupKind.HIGHLIGHT, listOf(NRect(0.1f, 0.1f, 0.5f, 0.15f), NRect(0.1f, 0.2f, 0.4f, 0.25f))),
            EditOp.Markup(0, MarkupKind.UNDERLINE, listOf(NRect(0.1f, 0.3f, 0.5f, 0.35f))),
            EditOp.Markup(0, MarkupKind.STRIKEOUT, listOf(NRect(0.1f, 0.4f, 0.5f, 0.45f))),
        ), 150f, out, "e", p, c).outputs.single().file
        PDDocument.load(f).use { doc ->
            val an = doc.getPage(0).annotations.filterIsInstance<PDAnnotationTextMarkup>()
            assertEquals(4, an.size)
            assertEquals(setOf("Highlight", "Underline", "StrikeOut"), an.map { it.subtype }.toSet())
            for (a in an) { assertEquals(8, a.quadPoints.size); assertTrue(a.appearance.normalAppearance.isStream) }
        }
    }

    @Test fun coverOnlyRedactionAdmitsTextRemains() {
        val src = TestPdfs.english(tmp.root, "s.pdf", 1, "SECRET")
        val r = edits.apply(src, listOf(EditOp.Redact(0, NRect(0.0f, 0.0f, 1f, 0.2f), com.sahiljadhav.pdfstudio.engine.features.RedactionMode.COVER_ONLY)), 150f, out, "e", p, c)
        assertTrue("cover-only keeps underlying text", TestPdfs.pageText(r.outputs.single().file, 1).contains("SECRET-P1"))
        assertTrue(r.notes.any { it.contains("still in the file") })
    }

    @Test fun secureRedactionRequiresARenderer() {
        val src = TestPdfs.english(tmp.root, "s.pdf", 1, "S")
        try {
            edits.apply(src, listOf(EditOp.Redact(0, NRect(0f, 0f, 1f, 1f), com.sahiljadhav.pdfstudio.engine.features.RedactionMode.SECURE_REMOVE)), 150f, out, "e", p, c)
            fail("expected failure")
        } catch (e: IllegalArgumentException) {
            assertTrue(out.listFiles()!!.isEmpty())
        }
    }

    @Test fun editOnMissingPageIsRejected() {
        try { edits.apply(TestPdfs.english(tmp.root, "s.pdf", 1, "S"), listOf(EditOp.Whiteout(5, NRect(0f, 0f, 1f, 1f))), 150f, out, "e", p, c); fail() } catch (e: IllegalArgumentException) {}
    }
}
