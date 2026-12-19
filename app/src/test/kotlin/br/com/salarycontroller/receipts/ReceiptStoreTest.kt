package br.com.salarycontroller.receipts

import android.content.Context
import android.content.pm.ProviderInfo
import android.os.ParcelFileDescriptor
import br.com.salarycontroller.calendar.CalendarEngine
import br.com.salarycontroller.calendar.InstallmentPlanner
import br.com.salarycontroller.data.SalaryDbHelper
import br.com.salarycontroller.data.SalaryRepository
import org.junit.After
import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertThrows
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import java.io.ByteArrayInputStream
import java.io.File

@RunWith(RobolectricTestRunner::class)
class ReceiptStoreTest {
    private lateinit var context: Context
    private lateinit var repository: SalaryRepository
    private lateinit var installment: InstallmentPlanner.PlannedInstallment
    private lateinit var store: ReceiptStore

    @Before
    fun setUp() {
        context = RuntimeEnvironment.getApplication()
        context.deleteDatabase(SalaryDbHelper.DATABASE_NAME)
        repository = SalaryRepository(context)
        val json = javaClass.classLoader.getResourceAsStream("manaus_2027.json")!!.use { input ->
            String(input.readAllBytes(), Charsets.UTF_8)
        }
        installment = InstallmentPlanner(CalendarEngine.fromJson(json))
            .planMonth(2027, 4, 10000L, 20000L, 0L, repository.getActiveEmployeeId())[0]
        repository.syncPlannedInstallments(listOf(installment))
        store = ReceiptStore(context, repository)
    }

    @After
    fun tearDown() {
        repository.close()
        context.deleteDatabase(SalaryDbHelper.DATABASE_NAME)
        val receiptDir = File(context.filesDir, "receipts")
        receiptDir.listFiles()?.forEach { it.delete() }
        receiptDir.delete()
    }

    @Test
    fun acceptsSupportedMimeTypesOnly() {
        assertTrue(ReceiptStore.isSupportedMime("application/pdf"))
        assertTrue(ReceiptStore.isSupportedMime("image/jpeg"))
        assertTrue(ReceiptStore.isSupportedMime("image/png"))
        assertTrue(ReceiptStore.isSupportedMime("image/gif"))
        assertTrue(ReceiptStore.isSupportedMime("image/webp"))
        assertFalse(ReceiptStore.isSupportedMime("image/heic"))
        assertFalse(ReceiptStore.isSupportedMime("text/plain"))
        assertFalse(ReceiptStore.isSupportedMime(null))
    }

    @Test
    fun rejectsMismatchedOrEmptyFileSignatures() {
        assertTrue(
            ReceiptStore.matchesSignature(
                "application/pdf",
                byteArrayOf('%'.code.toByte(), 'P'.code.toByte(), 'D'.code.toByte(), 'F'.code.toByte(), '-'.code.toByte()),
                5
            )
        )
        assertFalse(
            ReceiptStore.matchesSignature(
                "application/pdf",
                byteArrayOf('n'.code.toByte(), 'o'.code.toByte(), 'p'.code.toByte(), 'e'.code.toByte()),
                4
            )
        )
        assertTrue(
            ReceiptStore.matchesSignature(
                "image/png",
                byteArrayOf(0x89.toByte(), 'P'.code.toByte(), 'N'.code.toByte(), 'G'.code.toByte(), 13, 10, 26, 10),
                8
            )
        )
        assertFalse(
            ReceiptStore.matchesSignature(
                "image/png",
                byteArrayOf('P'.code.toByte(), 'D'.code.toByte(), 'F'.code.toByte()),
                3
            )
        )
    }

    @Test
    fun importsPdfToPrivateStorageAndRemovesFileAndMetadata() {
        val pdf = "%PDF-1.7\nminimal receipt".toByteArray(Charsets.US_ASCII)
        val receipt = store.importReceipt(installment.id, "receipt.pdf", "application/pdf", ByteArrayInputStream(pdf))
        assertEquals(1, store.list(installment.id).size)
        assertEquals(pdf.size.toLong(), receipt.sizeBytes)
        assertNotNull(store.fileForId(receipt.id))
        val stored = store.fileForId(receipt.id)!!
        assertTrue(stored.isFile)

        repository.close()
        repository = SalaryRepository(context)
        store = ReceiptStore(context, repository)
        assertEquals(1, store.list(installment.id).size)
        assertTrue(stored.isFile)

        val provider = ReceiptProvider()
        val providerInfo = ProviderInfo()
        providerInfo.authority = "br.com.salarycontroller.receipts"
        provider.attachInfo(context, providerInfo)
        assertEquals("application/pdf", provider.getType(store.contentUri(receipt)))
        ParcelFileDescriptor.AutoCloseInputStream(provider.openFile(store.contentUri(receipt), "r")).use { input ->
            assertArrayEquals(pdf, input.readAllBytes())
        }
        provider.onLowMemory()

        store.remove(receipt)
        assertTrue(store.list(installment.id).isEmpty())
        assertFalse(stored.exists())
    }

    @Test
    fun invalidContentIsRejectedAndNoCopyRemains() {
        assertThrows(IllegalArgumentException::class.java) {
            store.importReceipt(
                installment.id, "bad.pdf", "application/pdf",
                ByteArrayInputStream("not a pdf".toByteArray())
            )
        }
        assertTrue(store.list(installment.id).isEmpty())
    }

    @Test
    fun importsAndRemovesDailyPaymentReceipts() {
        val dayId = repository.addDailyWorkDay(
            "2027-01-05", br.com.salarycontroller.data.DailyWorkDay.WORKED, 12000L, 1000L
        )
        val payment = repository.recordDailyPayment(listOf(dayId), 13000L, "2027-01-05")
        val pdf = "%PDF-1.7\ndaily receipt".toByteArray(Charsets.US_ASCII)
        val receipt = store.importDailyPaymentReceipt(
            payment.id, "daily.pdf", "application/pdf", ByteArrayInputStream(pdf)
        )
        assertEquals(payment.id, receipt.dailyPaymentId)
        assertEquals(1, store.listForDailyPayment(payment.id).size)
        assertNotNull(store.fileForId(receipt.id))
        store.remove(receipt)
        assertTrue(store.listForDailyPayment(payment.id).isEmpty())
        assertEquals(null, store.fileForId(receipt.id))
    }
}
