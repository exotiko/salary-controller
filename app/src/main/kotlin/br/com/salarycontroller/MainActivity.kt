package br.com.salarycontroller

import android.Manifest
import android.app.AlertDialog
import android.content.ActivityNotFoundException
import android.content.DialogInterface
import android.content.Intent
import android.content.pm.PackageManager
import android.graphics.Insets
import android.graphics.Typeface
import android.net.Uri
import android.os.Build
import android.os.Bundle
import android.text.InputType
import android.util.TypedValue
import android.view.ContextThemeWrapper
import android.view.Gravity
import android.view.View
import android.view.WindowInsets
import android.widget.Button
import android.widget.EditText
import android.widget.LinearLayout
import android.widget.ScrollView
import android.widget.TextView
import android.widget.TimePicker
import android.widget.Toast
import androidx.activity.ComponentActivity
import androidx.activity.result.ActivityResultLauncher
import androidx.activity.result.contract.ActivityResultContracts
import br.com.salarycontroller.calendar.CalendarEngine
import br.com.salarycontroller.calendar.InstallmentPlanner
import br.com.salarycontroller.data.Installment
import br.com.salarycontroller.data.SalaryProfile
import br.com.salarycontroller.data.SalaryRepository
import br.com.salarycontroller.notifications.ReminderScheduler
import br.com.salarycontroller.receipts.ReceiptStore
import br.com.salarycontroller.updates.AppVersion
import br.com.salarycontroller.updates.UpdateInstallAction
import br.com.salarycontroller.updates.UpdateInstaller
import br.com.salarycontroller.updates.UpdateManager
import br.com.salarycontroller.updates.UpdateManifest
import br.com.salarycontroller.updates.UpdateSettings
import java.math.BigDecimal
import java.math.RoundingMode
import java.text.NumberFormat
import java.time.LocalDate
import java.time.YearMonth
import java.time.ZoneId
import java.time.format.DateTimeFormatter
import java.time.format.DateTimeParseException
import java.time.format.ResolverStyle
import java.util.Locale

/**
 * Single-screen salary ledger: adjusted pay dates, local reminders, received
 * amounts and receipts. Styled as a warm paper ledger with one ember accent
 * that marks the next unpaid installment and the main action.
 */
class MainActivity : ComponentActivity() {
    private var sansTypeface: Typeface? = null
    private var mediumTypeface: Typeface? = null
    private lateinit var repository: SalaryRepository
    private lateinit var planner: InstallmentPlanner
    private lateinit var updateManager: UpdateManager
    private lateinit var content: LinearLayout
    private var pendingReceiptInstallmentId: String? = null
    private var selectedMonth: YearMonth? = null

    private val receiptPicker: ActivityResultLauncher<Array<String>> =
        registerForActivityResult(ActivityResultContracts.OpenDocument()) { uri -> onReceiptSelected(uri) }

    private val notificationPermission: ActivityResultLauncher<String> =
        registerForActivityResult(ActivityResultContracts.RequestPermission()) { granted ->
            if (granted && this::repository.isInitialized) reschedulePending(repository.getProfile())
            Toast.makeText(
                this,
                if (granted) "Notificações ativadas" else "Permissão negada; as datas continuam visíveis no app",
                Toast.LENGTH_LONG
            ).show()
        }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        repository = SalaryRepository(this)
        try {
            val calendar = CalendarEngine.load(this)
            planner = InstallmentPlanner(calendar)
        } catch (e: Exception) {
            showFatal("Não foi possível carregar o calendário 2027: " + e.message)
            return
        }
        updateManager = UpdateManager(this)

        val scroll = ScrollView(this)
        scroll.setFillViewport(true)
        scroll.setClipToPadding(false)
        if (Build.VERSION.SDK_INT >= 30) {
            getWindow().setDecorFitsSystemWindows(false)
            scroll.setOnApplyWindowInsetsListener { view, insets ->
                val bars = insets.getInsets(WindowInsets.Type.systemBars())
                view.setPadding(bars.left, bars.top, bars.right, bars.bottom)
                insets
            }
        }
        content = LinearLayout(this)
        content.setOrientation(LinearLayout.VERTICAL)
        content.setPadding(dp(24), dp(20), dp(24), dp(24))
        scroll.addView(content)
        setContentView(scroll)
        // Refresh unpaid snapshots created by the earlier payment-week calculation.
        updateUnpaidFutureInstallments(repository.getProfile())
        requestNotificationPermissionIfNeeded()
        render()
    }

    override fun onDestroy() {
        if (this::updateManager.isInitialized) updateManager.close()
        if (this::repository.isInitialized) repository.close()
        super.onDestroy()
    }

    private fun render() {
        content.removeAllViews()
        val profile = repository.getProfile()

        addToContent(newText("Controle de salário", 28f, medium(), color(R.color.ink)), 0)
        addToContent(newText("Calendário selecionado: Manaus 2027", 13f, sans(), color(R.color.secondary)), 8)

        val currentMonth = selectedMonth ?: initialCalendarMonth()
        addToContent(
            actionButton("Configurar salário e lembrete", R.drawable.bg_button_secondary,
                R.color.ink, 15f) { showProfileDialog(profile) }, 24
        )
        addToContent(
            actionButton("Gerar parcelas de " + currentMonth.format(MONTH_YEAR_FORMAT),
                R.drawable.bg_button_primary, R.color.card, 15f) { generateMonth(profile, currentMonth) }, 8
        )
        addToContent(
            actionButton("Escolher outro mês de 2027", R.drawable.bg_button_secondary,
                R.color.ink, 15f) { showMonthPicker(profile) }, 8
        )
        if (currentMonth.monthValue < 12) {
            val followingMonth = currentMonth.plusMonths(1)
            addToContent(
                actionButton("Gerar parcelas de " + followingMonth.format(MONTH_YEAR_FORMAT),
                    R.drawable.bg_button_secondary, R.color.ink, 15f) { generateMonth(profile, followingMonth) }, 8
            )
        }
        addToContent(textAction("Ativar lembretes do sistema") { requestNotificationPermissionIfNeeded(true) }, 4)
        addToContent(textAction("Atualizar app") { showUpdateDialog() }, 4)

        val installments = repository.listInstallments()
        addSectionHeader(installments.size)
        if (installments.isEmpty()) {
            addEmptyState()
        } else {
            val nextUnpaidId = installments.firstOrNull { "UNPAID" == it.status }?.id
            for (installment in installments) {
                addInstallmentCard(installment, installment.id == nextUnpaidId)
            }
        }
        addToContent(
            newText("As datas fora de 2027 precisam de outro calendário selecionado",
                12f, sans(), color(R.color.muted)), 24
        )
    }

    private fun addSectionHeader(count: Int) {
        val row = LinearLayout(this)
        row.setOrientation(LinearLayout.HORIZONTAL)
        row.setGravity(Gravity.CENTER_VERTICAL)
        row.addView(newText("Parcelas", 18f, medium(), color(R.color.ink)))
        row.addView(View(this), LinearLayout.LayoutParams(0, 1, 1f))
        if (count > 0) {
            val total = newText(count.toString() + if (count == 1) " parcela" else " parcelas",
                13f, sans(), color(R.color.muted))
            total.setFontFeatureSettings("tnum")
            row.addView(total)
        }
        addToContent(row, 32)
    }

    private fun addEmptyState() {
        val card = LinearLayout(this)
        card.setOrientation(LinearLayout.VERTICAL)
        card.setBackgroundResource(R.drawable.bg_card)
        card.setPadding(dp(16), dp(16), dp(16), dp(16))
        card.addView(newText("Nenhuma parcela gerada ainda", 14f, sans(), color(R.color.secondary)))
        addToContent(card, 12)
    }

    private fun addInstallmentCard(installment: Installment, nextUp: Boolean) {
        val card = LinearLayout(this)
        card.setOrientation(LinearLayout.VERTICAL)
        card.setBackgroundResource(R.drawable.bg_card)
        card.setPadding(dp(16), dp(16), dp(16), dp(16))

        val due = LocalDate.parse(installment.dueDate)
        val header = LinearLayout(this)
        header.setOrientation(LinearLayout.HORIZONTAL)
        header.addView(
            buildDateSlip(due, nextUp),
            LinearLayout.LayoutParams(dp(64), LinearLayout.LayoutParams.WRAP_CONTENT)
        )

        val info = LinearLayout(this)
        info.setOrientation(LinearLayout.VERTICAL)
        val infoParams = LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f)
        infoParams.leftMargin = dp(12)
        header.addView(info, infoParams)

        info.addView(newText((if (installment.sequence == 1) "1ª" else "2ª") + " parcela",
            16f, medium(), color(R.color.ink)))
        val nominal = installment.nominalDate
        if (nominal != null && nominal != installment.dueDate) {
            val adjusted = newText(
                "Previsto " + LocalDate.parse(nominal).format(DAY_MONTH_FORMAT) +
                    " · ajustado para " + due.format(DAY_MONTH_FORMAT),
                12f, sans(), color(R.color.muted)
            )
            info.addView(adjusted, wrapParams(4))
        }
        info.addView(buildStatusRow(installment), wrapParams(4))
        card.addView(header)

        val divider = View(this)
        divider.setBackgroundColor(color(R.color.hairline))
        val dividerParams = LinearLayout.LayoutParams(LinearLayout.LayoutParams.MATCH_PARENT, dp(1))
        dividerParams.topMargin = dp(16)
        dividerParams.bottomMargin = dp(16)
        card.addView(divider, dividerParams)

        val received = "RECEIVED" == installment.status
        val transportCents = transportCents(installment)
        val totalCents = installment.expectedCents + transportCents
        card.addView(amountRow("Salário", formatCents(installment.expectedCents), false), wrapParams(0))
        card.addView(transportRow(installment, transportCents), wrapParams(8))

        val totalDivider = View(this)
        totalDivider.setBackgroundColor(color(R.color.hairline))
        val totalDividerParams = LinearLayout.LayoutParams(LinearLayout.LayoutParams.MATCH_PARENT, dp(1))
        totalDividerParams.topMargin = dp(12)
        totalDividerParams.bottomMargin = dp(12)
        card.addView(totalDivider, totalDividerParams)
        card.addView(amountRow("Total", formatCents(totalCents), true), wrapParams(0))
        if (received) {
            card.addView(
                amountRow("Recebido", formatCents(installment.actualCents ?: 0L), false),
                wrapParams(8)
            )
        }

        if (received) {
            addToCard(card, actionButton("Editar recebimento", R.drawable.bg_button_secondary,
                R.color.ink, 15f) { showReceivedDialog(installment) }, 16)
            addToCard(card, textAction("Marcar como aguardando") { confirmReopen(installment) }, 8)
        } else {
            addToCard(card, actionButton("Registrar recebimento", R.drawable.bg_button_ink,
                R.color.ink_soft, 15f) { showReceivedDialog(installment) }, 16)
            addToCard(card, textAction("Ausências · " + installment.absenceCount) {
                showAbsencesDialog(installment)
            }, 8)
        }
        val actionRow = LinearLayout(this)
        actionRow.setOrientation(LinearLayout.HORIZONTAL)
        actionRow.addView(textAction("Anexar comprovante") {
            pendingReceiptInstallmentId = installment.id
            receiptPicker.launch(arrayOf("image/*", "application/pdf"))
        }, LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f))
        val receiptCount = ReceiptStore(this, repository).list(installment.id).size
        val viewReceipts = textAction("Comprovantes · $receiptCount") { showReceipts(installment) }
        viewReceipts.setFontFeatureSettings("tnum")
        val receiptsParams = LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f)
        receiptsParams.leftMargin = dp(8)
        actionRow.addView(viewReceipts, receiptsParams)
        addToCard(card, actionRow, 8)

        addToContent(card, 12)
    }

    private fun buildDateSlip(due: LocalDate, nextUp: Boolean): LinearLayout {
        val slip = LinearLayout(this)
        slip.setOrientation(LinearLayout.VERTICAL)
        slip.setGravity(Gravity.CENTER_HORIZONTAL)
        slip.setBackgroundResource(if (nextUp) R.drawable.bg_slip_next else R.drawable.bg_slip)
        slip.setPadding(dp(4), dp(8), dp(4), dp(8))

        val main = color(if (nextUp) R.color.card else R.color.ink)
        val meta = color(if (nextUp) R.color.card else R.color.muted)
        slip.addView(
            newText(due.format(WEEKDAY_FORMAT).replace(".", ""), 12f, sans(), meta),
            LinearLayout.LayoutParams(LinearLayout.LayoutParams.WRAP_CONTENT, LinearLayout.LayoutParams.WRAP_CONTENT)
        )
        val day = newText(due.dayOfMonth.toString(), 26f, medium(), main)
        day.setFontFeatureSettings("tnum")
        slip.addView(day, wrapCentered(2))
        slip.addView(newText(due.format(SLIP_MONTH_FORMAT).replace(".", ""), 12f, sans(), meta), wrapCentered(2))
        return slip
    }

    private fun buildStatusRow(installment: Installment): LinearLayout {
        val received = "RECEIVED" == installment.status
        val row = LinearLayout(this)
        row.setOrientation(LinearLayout.HORIZONTAL)
        row.setGravity(Gravity.CENTER_VERTICAL)
        val dot = View(this)
        dot.setBackgroundResource(if (received) R.drawable.bg_dot_received else R.drawable.bg_dot_waiting)
        row.addView(dot, LinearLayout.LayoutParams(dp(8), dp(8)))
        val label = if (received) "Recebido em " + formatDate(installment.receivedDate) else "Aguardando pagamento"
        val textParams = LinearLayout.LayoutParams(
            LinearLayout.LayoutParams.WRAP_CONTENT, LinearLayout.LayoutParams.WRAP_CONTENT
        )
        textParams.leftMargin = dp(8)
        row.addView(newText(label, 13f, sans(), color(if (received) R.color.received else R.color.secondary)), textParams)
        return row
    }

    private fun amountRow(label: String, value: String, emphasized: Boolean): LinearLayout {
        val row = LinearLayout(this)
        row.setOrientation(LinearLayout.HORIZONTAL)
        row.setGravity(Gravity.CENTER_VERTICAL)
        row.addView(newText(label, 12f, sans(), color(R.color.muted)))
        row.addView(View(this), LinearLayout.LayoutParams(0, 1, 1f))
        val figure = newText(value, if (emphasized) 24f else 18f, medium(), color(R.color.ink))
        figure.setFontFeatureSettings("tnum")
        row.addView(figure)
        return row
    }

    private fun transportRow(installment: Installment, transportCents: Long): LinearLayout {
        val row = LinearLayout(this)
        row.setOrientation(LinearLayout.HORIZONTAL)
        row.setGravity(Gravity.CENTER_VERTICAL)
        val labels = LinearLayout(this)
        labels.setOrientation(LinearLayout.VERTICAL)
        labels.addView(newText("Transporte", 12f, sans(), color(R.color.muted)))
        labels.addView(newText(transportBasis(installment), 12f, sans(), color(R.color.muted)), wrapParams(2))
        row.addView(labels, LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f))
        val figure = newText(formatCents(transportCents), 18f, medium(), color(R.color.ink))
        figure.setFontFeatureSettings("tnum")
        val figureParams = LinearLayout.LayoutParams(
            LinearLayout.LayoutParams.WRAP_CONTENT, LinearLayout.LayoutParams.WRAP_CONTENT
        )
        figureParams.leftMargin = dp(12)
        row.addView(figure, figureParams)
        return row
    }

    private fun transportBasis(installment: Installment): String {
        val periodStartText = installment.transportWeekStart ?: return "Período não calculado"
        val start = LocalDate.parse(periodStartText)
        val end = InstallmentPlanner.paymentPeriodEnd(installment.year, installment.month, installment.sequence)
        val days = installment.transportWeekBusinessDays.toString() +
            if (installment.transportWeekBusinessDays == 1) " dia útil" else " dias úteis"
        val absences = if (installment.absenceCount == 0) "" else
            " · " + installment.absenceCount + if (installment.absenceCount == 1) " falta" else " faltas"
        return "Período " + start.format(DAY_MONTH_FORMAT) + "–" + end.format(DAY_MONTH_FORMAT) +
            " · " + days + absences
    }

    private fun transportCents(installment: Installment): Long =
        InstallmentPlanner.transportCents(
            installment.transportWeekBusinessDays, installment.absenceCount, installment.transportDailyCents
        )

    private fun confirmReopen(installment: Installment) {
        showDialog(
            dialogBuilder()
                .setTitle("Reabrir parcela")
                .setMessage("Marcar esta parcela novamente como aguardando pagamento?")
                .setNegativeButton("Cancelar", null)
                .setPositiveButton("Confirmar") { _, _ ->
                    repository.markUnpaid(installment.id)
                    reschedulePending(repository.getProfile())
                    render()
                }
        )
    }

    private fun showProfileDialog(profile: SalaryProfile) {
        val form = formLayout()

        val name = field("Nome")
        name.setText(profile.personName)
        addLabeledField(form, "Nome (opcional)", name, 8)

        val firstAmount = amountField()
        firstAmount.setText(formatCents(profile.firstExpectedCents))
        addLabeledField(form, "Valor esperado · 1ª parcela (R$)", firstAmount, 12)

        val secondAmount = amountField()
        secondAmount.setText(formatCents(profile.secondExpectedCents))
        addLabeledField(form, "Valor esperado · 2ª parcela (R$)", secondAmount, 12)

        val transportDaily = amountField()
        transportDaily.setText(formatCents(profile.transportDailyCents))
        addLabeledField(form, "Transporte por dia útil (R$)", transportDaily, 12)

        val time = TimePicker(this)
        time.setIs24HourView(true)
        time.setHour(profile.reminderHour)
        time.setMinute(profile.reminderMinute)
        form.addView(fieldLabel("Horário do lembrete"), wrapParams(12))
        form.addView(time, wrapParams(4))

        val scroll = ScrollView(this)
        scroll.addView(form)

        val dialog = showDialog(
            dialogBuilder()
                .setTitle("Configuração do salário")
                .setView(scroll)
                .setNegativeButton("Cancelar", null)
                .setPositiveButton("Salvar", null)
        )
        dialog.getButton(DialogInterface.BUTTON_POSITIVE).setOnClickListener {
            try {
                repository.saveProfile(
                    name.getText().toString(), parseCents(firstAmount.getText().toString()),
                    parseCents(secondAmount.getText().toString()), parseCents(transportDaily.getText().toString()),
                    time.getHour() ?: profile.reminderHour, time.getMinute() ?: profile.reminderMinute
                )
                val updatedProfile = repository.getProfile()
                updateUnpaidFutureInstallments(updatedProfile)
                reschedulePending(updatedProfile)
                dialog.dismiss()
                render()
            } catch (ex: IllegalArgumentException) {
                toast(ex.message)
            }
        }
    }

    private fun formLayout(): LinearLayout {
        val form = LinearLayout(this)
        form.setOrientation(LinearLayout.VERTICAL)
        form.setPadding(dp(24), dp(4), dp(24), dp(4))
        return form
    }

    private fun fieldLabel(text: String): TextView = newText(text, 12f, sans(), color(R.color.muted))

    private fun addLabeledField(form: LinearLayout, label: String, input: EditText, topMarginDp: Int) {
        form.addView(fieldLabel(label), wrapParams(topMarginDp))
        form.addView(input, wrapParams(4))
    }

    private fun field(hint: String): EditText {
        val input = EditText(this)
        input.setSingleLine(true)
        input.setHint(hint)
        input.setHintTextColor(color(R.color.muted))
        input.setTextColor(color(R.color.ink))
        input.setTextSize(TypedValue.COMPLEX_UNIT_SP, 15f)
        input.setTypeface(sans())
        input.setBackgroundResource(R.drawable.bg_input)
        input.setPadding(dp(12), dp(12), dp(12), dp(12))
        input.setIncludeFontPadding(false)
        input.setMinHeight(dp(44))
        return input
    }

    private fun amountField(): EditText {
        val input = field("0,00")
        input.setInputType(InputType.TYPE_CLASS_NUMBER or InputType.TYPE_NUMBER_FLAG_DECIMAL)
        return input
    }

    private fun initialCalendarMonth(): YearMonth {
        val today = YearMonth.now(ZoneId.of(CalendarEngine.ZONE_ID))
        return CalendarEngine.initialCoverageMonth(today.year, today.monthValue)
    }

    private fun showMonthPicker(profile: SalaryProfile) {
        val months = Array<CharSequence>(12) { index ->
            YearMonth.of(CalendarEngine.COVERAGE_YEAR, index + 1).format(MONTH_NAME_FORMAT)
        }
        showDialog(dialogBuilder().setTitle("Escolha o mês de 2027")
            .setItems(months) { _, which ->
                val month = YearMonth.of(CalendarEngine.COVERAGE_YEAR, which + 1)
                selectedMonth = month
                generateMonth(profile, month)
            })
    }

    private fun generateMonth(profile: SalaryProfile, month: YearMonth) {
        try {
            if (month.year != CalendarEngine.COVERAGE_YEAR) {
                throw CalendarEngine.OutsideCalendarCoverageException(month.year)
            }
            val plans = planner.planMonth(
                month.year, month.monthValue,
                profile.firstExpectedCents, profile.secondExpectedCents, profile.transportDailyCents
            )
            repository.syncPlannedInstallments(plans)
            val scheduler = ReminderScheduler(this, repository)
            for (plan in plans) {
                val saved = repository.getInstallment(plan.id)
                if (saved != null && "UNPAID" == saved.status) {
                    scheduler.scheduleInstallment(saved, profile.reminderHour, profile.reminderMinute)
                }
            }
            render()
        } catch (e: RuntimeException) {
            toast(e.message)
        }
    }

    private fun showReceivedDialog(installment: Installment) {
        val today = LocalDate.now(ZoneId.of(CalendarEngine.ZONE_ID))
        val receiptDate = installment.receivedDate?.let { LocalDate.parse(it) } ?: today
        val form = formLayout()
        val actual = amountField()
        actual.setText(formatCents(installment.actualCents ?: installment.expectedCents))
        addLabeledField(form, "Valor recebido · salário + transporte (R$)", actual, 8)
        val date = field("dd/mm/aaaa")
        date.setInputType(InputType.TYPE_CLASS_DATETIME or InputType.TYPE_DATETIME_VARIATION_DATE)
        date.setText(receiptDate.format(DATE_FORMAT))
        addLabeledField(form, "Data do recebimento (dd/mm/aaaa)", date, 12)

        val dialog = showDialog(
            dialogBuilder()
                .setTitle("Registrar pagamento")
                .setView(form)
                .setNegativeButton("Cancelar", null)
                .setPositiveButton("Salvar", null)
        )
        dialog.getButton(DialogInterface.BUTTON_POSITIVE).setOnClickListener {
            try {
                repository.markReceived(
                    installment.id, parseCents(actual.getText().toString()),
                    parseDateInput(date.getText().toString()).toString()
                )
                ReminderScheduler(this, repository).cancelInstallment(installment.id)
                dialog.dismiss()
                render()
            } catch (ex: IllegalArgumentException) {
                toast(ex.message)
            }
        }
    }

    private fun showAbsencesDialog(installment: Installment) {
        if ("UNPAID" != installment.status) {
            toast("Reabra a parcela para editar ausências")
            return
        }
        if (installment.transportWeekStart == null) {
            toast("Gere as parcelas novamente para calcular o período de transporte")
            return
        }
        val businessDays: List<LocalDate> = try {
            planner.paymentPeriodBusinessDates(installment.year, installment.month, installment.sequence)
        } catch (e: RuntimeException) {
            toast(e.message)
            return
        }
        val existing = repository.listAbsenceDates(installment.id)
        val labels = Array<CharSequence>(businessDays.size) { i ->
            businessDays[i].format(ABSENCE_DAY_FORMAT).replace(".", "")
        }
        val checked = BooleanArray(businessDays.size) { i -> existing.contains(businessDays[i].toString()) }
        val selected = checked.copyOf()
        val dialog = showDialog(
            dialogBuilder()
                .setTitle("Ausências · " + (if (installment.sequence == 1) "1ª" else "2ª") + " parcela")
                .setMultiChoiceItems(labels, checked) { _, which, isChecked -> selected[which] = isChecked }
                .setNegativeButton("Cancelar", null)
                .setPositiveButton("Salvar", null)
        )
        dialog.getButton(DialogInterface.BUTTON_POSITIVE).setOnClickListener {
            try {
                for (i in businessDays.indices) {
                    val date = businessDays[i].toString()
                    val had = existing.contains(date)
                    if (selected[i] && !had) repository.addAbsence(installment.id, date)
                    if (!selected[i] && had) repository.removeAbsence(installment.id, date)
                }
                dialog.dismiss()
                render()
            } catch (e: RuntimeException) {
                toast(e.message)
            }
        }
    }

    private fun onReceiptSelected(uri: Uri?) {
        val installmentId = pendingReceiptInstallmentId
        if (uri == null || installmentId == null) return
        try {
            val store = ReceiptStore(this, repository)
            store.importReceipt(installmentId, uri)
            toast("Comprovante salvo neste dispositivo")
            render()
        } catch (e: Exception) {
            toast("Não foi possível salvar o comprovante: " + e.message)
        } finally {
            pendingReceiptInstallmentId = null
        }
    }

    private fun showReceipts(installment: Installment) {
        val receipts = ReceiptStore(this, repository).list(installment.id)
        if (receipts.isEmpty()) {
            toast("Nenhum comprovante anexado")
            return
        }
        val names = Array<CharSequence>(receipts.size) { index -> receipts[index].displayName }
        showDialog(dialogBuilder().setTitle("Comprovantes")
            .setItems(names) { _, which -> showReceiptActions(receipts[which]) })
    }

    private fun showReceiptActions(receipt: ReceiptStore.Receipt) {
        showDialog(
            dialogBuilder()
                .setMessage("O que fazer com " + receipt.displayName + "?")
                .setNegativeButton("Cancelar", null)
                .setNeutralButton("Remover") { _, _ ->
                    ReceiptStore(this, repository).remove(receipt)
                    render()
                }
                .setPositiveButton("Abrir") { _, _ -> openReceipt(receipt) }
        )
    }

    private fun openReceipt(receipt: ReceiptStore.Receipt) {
        try {
            val intent = Intent(Intent.ACTION_VIEW)
            intent.setDataAndType(ReceiptStore(this, repository).contentUri(receipt), receipt.mimeType)
            intent.addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
            startActivity(intent)
        } catch (e: Exception) {
            toast("Nenhum app disponível para abrir este comprovante")
        }
    }

    private fun requestNotificationPermissionIfNeeded(explicit: Boolean = false) {
        if (Build.VERSION.SDK_INT >= 33 && checkSelfPermission(Manifest.permission.POST_NOTIFICATIONS) != PackageManager.PERMISSION_GRANTED) {
            if (explicit || shouldShowRequestPermissionRationale(Manifest.permission.POST_NOTIFICATIONS)) {
                notificationPermission.launch(Manifest.permission.POST_NOTIFICATIONS)
            }
        }
    }

    private fun reschedulePending(profile: SalaryProfile) {
        val scheduler = ReminderScheduler(this, repository)
        for (installment in repository.listUnpaidInstallments()) {
            scheduler.scheduleInstallment(installment, profile.reminderHour, profile.reminderMinute)
        }
    }

    private fun updateUnpaidFutureInstallments(profile: SalaryProfile) {
        val today = LocalDate.now(ZoneId.of(CalendarEngine.ZONE_ID))
        for (installment in repository.listUnpaidInstallments()) {
            val dueDate = LocalDate.parse(installment.dueDate)
            if (dueDate.isBefore(today) || installment.year != CalendarEngine.COVERAGE_YEAR) continue
            repository.syncPlannedInstallments(
                planner.planMonth(
                    installment.year, installment.month,
                    profile.firstExpectedCents, profile.secondExpectedCents, profile.transportDailyCents
                ),
                today
            )
        }
    }

    private fun showUpdateDialog() {
        val settings = UpdateSettings(this)
        val form = formLayout()

        val serverUrl = field("http://192.168.0.10:8080")
        serverUrl.setInputType(InputType.TYPE_CLASS_TEXT or InputType.TYPE_TEXT_VARIATION_URI)
        serverUrl.setText(settings.getServerUrl() ?: "")
        addLabeledField(form, "Servidor local (rede local)", serverUrl, 8)

        val status = newText("Informe o servidor local e toque em verificar.", 13f, sans(), color(R.color.secondary))
        form.addView(status, wrapParams(12))

        var availableManifest: UpdateManifest? = null

        val saveButton = actionButton("Salvar endereço", R.drawable.bg_button_secondary,
            R.color.ink, 15f) {}
        val checkButton = actionButton("Verificar atualização", R.drawable.bg_button_primary,
            R.color.card, 15f) {}
        val installButton = actionButton("Baixar e instalar", R.drawable.bg_button_ink,
            R.color.ink_soft, 15f) {}
        installButton.visibility = View.GONE
        form.addView(saveButton, wrapParams(8))
        form.addView(checkButton, wrapParams(8))
        form.addView(installButton, wrapParams(8))

        saveButton.setOnClickListener {
            try {
                val normalized = settings.saveServerUrl(serverUrl.text.toString())
                serverUrl.setText(normalized)
                status.setText("Endereço salvo.")
            } catch (e: IllegalArgumentException) {
                status.setText(e.message ?: "Endereço inválido.")
            }
        }

        checkButton.setOnClickListener {
            val baseUrl = try {
                settings.saveServerUrl(serverUrl.text.toString())
            } catch (e: IllegalArgumentException) {
                status.setText(e.message ?: "Endereço inválido.")
                return@setOnClickListener
            }
            serverUrl.setText(baseUrl)
            availableManifest = null
            installButton.visibility = View.GONE
            setUpdateControls(saveButton, checkButton, installButton, false)
            status.setText("Verificando atualização…")
            updateManager.checkForUpdate(baseUrl) { result ->
                if (isFinishing || isDestroyed) return@checkForUpdate
                setUpdateControls(saveButton, checkButton, installButton, true)
                result.fold(
                    onSuccess = { manifest ->
                        if (manifest.isNewerThan(AppVersion.versionCode(this))) {
                            availableManifest = manifest
                            installButton.visibility = View.VISIBLE
                            installButton.isEnabled = true
                            val notes = manifest.notes?.let { "\n$it" } ?: ""
                            status.setText("Versão " + manifest.versionName + " disponível." + notes)
                        } else {
                            status.setText("O app já está atualizado (" + AppVersion.versionName(this) + ").")
                        }
                    },
                    onFailure = { error ->
                        status.setText("Não foi possível verificar: " + (error.message ?: "falha na rede"))
                    }
                )
            }
        }

        installButton.setOnClickListener {
            val manifest = availableManifest
            val baseUrl = settings.getServerUrl()
            if (manifest == null || baseUrl == null) {
                status.setText("Verifique uma atualização primeiro.")
                return@setOnClickListener
            }
            setUpdateControls(saveButton, checkButton, installButton, false)
            status.setText("Baixando e verificando atualização…")
            updateManager.downloadUpdate(
                baseUrl, manifest, AppVersion.versionCode(this),
                { downloaded, total ->
                    if (!isFinishing && !isDestroyed) {
                        if (total != null && total > 0) {
                            val percent = ((downloaded * 100) / total).coerceIn(0, 100)
                            status.setText("Baixando atualização… $percent%")
                        } else {
                            status.setText("Baixando atualização…")
                        }
                    }
                }
            ) { result ->
                if (isFinishing || isDestroyed) return@downloadUpdate
                setUpdateControls(saveButton, checkButton, installButton, true)
                result.fold(
                    onSuccess = {
                        status.setText("Atualização baixada e verificada.")
                        launchVerifiedUpdateInstaller()
                    },
                    onFailure = { error ->
                        status.setText("Falha na atualização: " + (error.message ?: "download inválido"))
                    }
                )
            }
        }

        val scroll = ScrollView(this)
        scroll.addView(form)
        showDialog(
            dialogBuilder()
                .setTitle("Atualizar app")
                .setView(scroll)
                .setNegativeButton("Fechar", null)
        )
    }

    private fun setUpdateControls(
        saveButton: Button,
        checkButton: Button,
        installButton: Button,
        enabled: Boolean
    ) {
        saveButton.isEnabled = enabled
        checkButton.isEnabled = enabled
        installButton.isEnabled = enabled && installButton.visibility == View.VISIBLE
    }

    private fun launchVerifiedUpdateInstaller() {
        val action = UpdateInstaller.resolveInstallAction(this)
        try {
            when (action) {
                is UpdateInstallAction.RequestInstallPermission -> {
                    toast("Permita instalar apps desconhecidos para este app e tente novamente")
                    startActivity(action.intent)
                }
                is UpdateInstallAction.OpenInstaller -> startActivity(action.intent)
            }
        } catch (e: ActivityNotFoundException) {
            toast("Instalador do sistema indisponível")
        }
    }

    private fun showFatal(message: String) {
        showDialog(dialogBuilder().setTitle("Erro").setMessage(message).setPositiveButton("OK", null))
    }

    private fun dialogBuilder(): AlertDialog.Builder =
        AlertDialog.Builder(ContextThemeWrapper(this, R.style.AppDialogTheme))

    private fun showDialog(builder: AlertDialog.Builder): AlertDialog {
        val dialog = builder.show()
        styleDialogButton(dialog, DialogInterface.BUTTON_POSITIVE, R.color.accent)
        styleDialogButton(dialog, DialogInterface.BUTTON_NEGATIVE, R.color.secondary)
        styleDialogButton(dialog, DialogInterface.BUTTON_NEUTRAL, R.color.danger)
        return dialog
    }

    private fun styleDialogButton(dialog: AlertDialog, which: Int, colorRes: Int) {
        val button = dialog.getButton(which) ?: return
        button.setAllCaps(false)
        button.setLetterSpacing(0f)
        button.setTypeface(medium())
        button.setTextColor(color(colorRes))
    }

    private fun actionButton(
        text: String,
        backgroundRes: Int,
        textColorRes: Int,
        sizeSp: Float,
        listener: View.OnClickListener
    ): Button = styledButton(text, backgroundRes, textColorRes, sizeSp, 48, listener)

    private fun textAction(text: String, listener: View.OnClickListener): Button =
        styledButton(text, R.drawable.bg_button_text, R.color.secondary, 14f, 44, listener)

    private fun styledButton(
        text: String,
        backgroundRes: Int,
        textColorRes: Int,
        sizeSp: Float,
        minHeightDp: Int,
        listener: View.OnClickListener
    ): Button {
        val button = Button(this)
        button.setAllCaps(false)
        button.setBackgroundResource(backgroundRes)
        button.setStateListAnimator(null)
        button.setElevation(0f)
        button.setText(text)
        button.setTextColor(color(textColorRes))
        button.setTextSize(TypedValue.COMPLEX_UNIT_SP, sizeSp)
        button.setTypeface(medium())
        button.setLetterSpacing(0f)
        button.setIncludeFontPadding(false)
        button.setGravity(Gravity.CENTER)
        button.setMinHeight(dp(minHeightDp))
        button.setMinimumHeight(dp(minHeightDp))
        button.setPadding(dp(16), dp(10), dp(16), dp(10))
        button.setOnClickListener(listener)
        return button
    }

    private fun sans(): Typeface {
        val cached = sansTypeface
        if (cached != null) return cached
        val created = Typeface.create("sans-serif", Typeface.NORMAL)
        sansTypeface = created
        return created
    }

    private fun medium(): Typeface {
        val cached = mediumTypeface
        if (cached != null) return cached
        val created = Typeface.create("sans-serif-medium", Typeface.NORMAL)
        mediumTypeface = created
        return created
    }

    private fun newText(value: String, sizeSp: Float, typeface: Typeface, textColor: Int): TextView {
        val text = TextView(this)
        text.setText(value)
        text.setTextSize(TypedValue.COMPLEX_UNIT_SP, sizeSp)
        text.setTypeface(typeface)
        text.setTextColor(textColor)
        text.setIncludeFontPadding(false)
        text.setLetterSpacing(0f)
        return text
    }

    private fun addToContent(view: View, topMarginDp: Int) {
        content.addView(view, wrapParams(topMarginDp))
    }

    private fun addToCard(card: LinearLayout, view: View, topMarginDp: Int) {
        card.addView(view, wrapParams(topMarginDp))
    }

    private fun wrapParams(topMarginDp: Int): LinearLayout.LayoutParams {
        val params = LinearLayout.LayoutParams(
            LinearLayout.LayoutParams.MATCH_PARENT, LinearLayout.LayoutParams.WRAP_CONTENT
        )
        params.topMargin = dp(topMarginDp)
        return params
    }

    private fun wrapCentered(topMarginDp: Int): LinearLayout.LayoutParams {
        val params = LinearLayout.LayoutParams(
            LinearLayout.LayoutParams.WRAP_CONTENT, LinearLayout.LayoutParams.WRAP_CONTENT
        )
        params.topMargin = dp(topMarginDp)
        return params
    }

    private fun color(colorRes: Int): Int = getColor(colorRes)

    private fun dp(value: Int): Int = Math.round(value * resources.displayMetrics.density)

    private fun formatCents(cents: Long?): String = formatCentsForLocale(cents ?: 0L)

    private fun formatDate(iso: String?): String {
        if (iso == null) return "—"
        return LocalDate.parse(iso).format(DATE_FORMAT)
    }

    private fun toast(message: String?) {
        Toast.makeText(this, message, Toast.LENGTH_LONG).show()
    }

    companion object {
        private val PT_BR = Locale("pt", "BR")
        private val DATE_FORMAT = DateTimeFormatter.ofPattern("dd/MM/yyyy", PT_BR)
        private val DATE_PARSE_FORMAT = DateTimeFormatter.ofPattern("dd/MM/uuuu", PT_BR)
            .withResolverStyle(ResolverStyle.STRICT)
        private val DAY_MONTH_FORMAT = DateTimeFormatter.ofPattern("dd/MM", PT_BR)
        private val MONTH_YEAR_FORMAT = DateTimeFormatter.ofPattern("MM/yyyy", PT_BR)
        private val WEEKDAY_FORMAT = DateTimeFormatter.ofPattern("EEE", PT_BR)
        private val SLIP_MONTH_FORMAT = DateTimeFormatter.ofPattern("MMM yyyy", PT_BR)
        private val MONTH_NAME_FORMAT = DateTimeFormatter.ofPattern("MMMM", PT_BR)
        private val ABSENCE_DAY_FORMAT = DateTimeFormatter.ofPattern("EEE dd/MM", PT_BR)

        @JvmStatic
        fun parseCents(input: String): Long {
            var normalized = input.trim().replace("R$", "").replace(Regex("[\\s\\u00A0\\u202F]"), "")
            if (normalized.isEmpty()) throw IllegalArgumentException("Informe um valor.")
            if (normalized.startsWith("-")) throw IllegalArgumentException("O valor não pode ser negativo.")
            if (normalized.contains(",")) normalized = normalized.replace(".", "").replace(',', '.')
            try {
                return BigDecimal(normalized).movePointRight(2).setScale(0, RoundingMode.HALF_UP).longValueExact()
            } catch (e: Exception) {
                throw IllegalArgumentException("Valor inválido.")
            }
        }

        @JvmStatic
        fun formatCentsForLocale(cents: Long): String {
            val format = NumberFormat.getCurrencyInstance(PT_BR)
            format.setMinimumFractionDigits(2)
            format.setMaximumFractionDigits(2)
            return format.format(BigDecimal.valueOf(cents, 2))
        }

        @JvmStatic
        fun parseDateInput(input: String?): LocalDate {
            val normalized = input?.trim() ?: ""
            if (normalized.isEmpty()) throw IllegalArgumentException("Informe a data do recebimento.")
            try {
                return LocalDate.parse(normalized, DATE_PARSE_FORMAT)
            } catch (e: DateTimeParseException) {
                throw IllegalArgumentException("Data inválida. Use dd/mm/aaaa.")
            }
        }
    }
}
