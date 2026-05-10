package com.ambientprescription.ui.adapters

import android.view.LayoutInflater
import android.view.View
import android.view.ViewGroup
import android.widget.TextView
import androidx.recyclerview.widget.RecyclerView
import com.ambientprescription.R
import com.ambientprescription.data.models.*

/**
 * Renders the structured prescription in Panel 3 using sectioned cards:
 *   1. Chief Complaints
 *   2. Clinical Findings
 *   3. Lab Reports (submitted by patient)
 *   4. Lab Tests Ordered
 *   5. Medicines Prescribed
 *   6. Follow-up / Advice
 */
class PrescriptionAdapter : RecyclerView.Adapter<RecyclerView.ViewHolder>() {

    companion object {
        const val VIEW_HEADER = 0
        const val VIEW_COMPLAINT = 1
        const val VIEW_FINDING = 2
        const val VIEW_LAB_RESULT = 3
        const val VIEW_LAB_TEST = 4
        const val VIEW_MEDICINE = 5
        const val VIEW_ADVICE = 6
    }

    private val items: MutableList<PrescriptionItem> = mutableListOf()

    sealed class PrescriptionItem {
        data class Header(val title: String) : PrescriptionItem()
        data class Complaint(val text: String) : PrescriptionItem()
        data class FindingItem(val finding: Finding) : PrescriptionItem()
        data class LabResultItem(val result: LabResult) : PrescriptionItem()
        data class LabTestItem(val test: LabTest) : PrescriptionItem()
        data class MedicineItem(val medicine: Medicine) : PrescriptionItem()
        data class AdviceItem(val followUp: String, val advice: String) : PrescriptionItem()
    }

    fun setPrescription(prescription: PrescriptionData) {
        items.clear()

        if (prescription.chiefComplaints.isNotEmpty()) {
            items.add(PrescriptionItem.Header("Chief Complaints"))
            prescription.chiefComplaints.forEach { items.add(PrescriptionItem.Complaint(it)) }
        }
        if (prescription.findings.isNotEmpty()) {
            items.add(PrescriptionItem.Header("Clinical Findings"))
            prescription.findings.forEach { items.add(PrescriptionItem.FindingItem(it)) }
        }
        if (prescription.labReports.isNotEmpty()) {
            items.add(PrescriptionItem.Header("Lab Reports"))
            prescription.labReports.forEach { items.add(PrescriptionItem.LabResultItem(it)) }
        }
        if (prescription.labTestsOrdered.isNotEmpty()) {
            items.add(PrescriptionItem.Header("Lab Tests Ordered"))
            prescription.labTestsOrdered.forEach { items.add(PrescriptionItem.LabTestItem(it)) }
        }
        if (prescription.medicines.isNotEmpty()) {
            items.add(PrescriptionItem.Header("Medicines Prescribed"))
            prescription.medicines.forEach { items.add(PrescriptionItem.MedicineItem(it)) }
        }
        if (prescription.followUpDate.isNotBlank() || prescription.advice.isNotBlank()) {
            items.add(PrescriptionItem.Header("Advice & Follow-up"))
            items.add(PrescriptionItem.AdviceItem(prescription.followUpDate, prescription.advice))
        }

        notifyDataSetChanged()
    }

    override fun getItemViewType(position: Int) = when (items[position]) {
        is PrescriptionItem.Header -> VIEW_HEADER
        is PrescriptionItem.Complaint -> VIEW_COMPLAINT
        is PrescriptionItem.FindingItem -> VIEW_FINDING
        is PrescriptionItem.LabResultItem -> VIEW_LAB_RESULT
        is PrescriptionItem.LabTestItem -> VIEW_LAB_TEST
        is PrescriptionItem.MedicineItem -> VIEW_MEDICINE
        is PrescriptionItem.AdviceItem -> VIEW_ADVICE
    }

    override fun onCreateViewHolder(parent: ViewGroup, viewType: Int): RecyclerView.ViewHolder {
        val inflater = LayoutInflater.from(parent.context)
        return when (viewType) {
            VIEW_HEADER -> HeaderVH(inflater.inflate(R.layout.item_prescription_header, parent, false))
            VIEW_MEDICINE -> MedicineVH(inflater.inflate(R.layout.item_medicine, parent, false))
            VIEW_LAB_RESULT -> LabResultVH(inflater.inflate(R.layout.item_lab_result, parent, false))
            VIEW_LAB_TEST -> LabTestVH(inflater.inflate(R.layout.item_lab_test, parent, false))
            VIEW_FINDING -> FindingVH(inflater.inflate(R.layout.item_finding, parent, false))
            VIEW_ADVICE -> AdviceVH(inflater.inflate(R.layout.item_advice, parent, false))
            else -> ComplaintVH(inflater.inflate(R.layout.item_complaint, parent, false))
        }
    }

    override fun onBindViewHolder(holder: RecyclerView.ViewHolder, position: Int) {
        when (val item = items[position]) {
            is PrescriptionItem.Header -> (holder as HeaderVH).bind(item.title)
            is PrescriptionItem.Complaint -> (holder as ComplaintVH).bind(item.text)
            is PrescriptionItem.FindingItem -> (holder as FindingVH).bind(item.finding)
            is PrescriptionItem.LabResultItem -> (holder as LabResultVH).bind(item.result)
            is PrescriptionItem.LabTestItem -> (holder as LabTestVH).bind(item.test)
            is PrescriptionItem.MedicineItem -> (holder as MedicineVH).bind(item.medicine)
            is PrescriptionItem.AdviceItem -> (holder as AdviceVH).bind(item.followUp, item.advice)
        }
    }

    override fun getItemCount() = items.size

    // ─── ViewHolders ──────────────────────────────────────────────────────────

    class HeaderVH(view: View) : RecyclerView.ViewHolder(view) {
        private val tv: TextView = view.findViewById(R.id.tvSectionHeader)
        fun bind(title: String) { tv.text = title }
    }

    class ComplaintVH(view: View) : RecyclerView.ViewHolder(view) {
        private val tv: TextView = view.findViewById(R.id.tvComplaint)
        fun bind(text: String) { tv.text = "• $text" }
    }

    class FindingVH(view: View) : RecyclerView.ViewHolder(view) {
        private val tvSystem: TextView = view.findViewById(R.id.tvSystem)
        private val tvDesc: TextView = view.findViewById(R.id.tvFindingDesc)
        fun bind(finding: Finding) {
            tvSystem.text = finding.system
            tvDesc.text = finding.description
        }
    }

    class LabResultVH(view: View) : RecyclerView.ViewHolder(view) {
        private val tvName: TextView = view.findViewById(R.id.tvTestName)
        private val tvValue: TextView = view.findViewById(R.id.tvTestValue)
        private val tvRef: TextView = view.findViewById(R.id.tvRefRange)
        private val tvInterp: TextView = view.findViewById(R.id.tvInterpretation)
        fun bind(result: LabResult) {
            tvName.text = result.testName
            tvValue.text = "${result.value} ${result.unit}".trim()
            tvRef.text = "Ref: ${result.referenceRange}".takeIf { result.referenceRange.isNotBlank() } ?: ""
            tvInterp.text = result.interpretation
            tvInterp.visibility = if (result.interpretation.isNotBlank()) View.VISIBLE else View.GONE
        }
    }

    class LabTestVH(view: View) : RecyclerView.ViewHolder(view) {
        private val tvName: TextView = view.findViewById(R.id.tvLabTestName)
        private val tvInstr: TextView = view.findViewById(R.id.tvLabTestInstructions)
        private val tvUrgency: TextView = view.findViewById(R.id.tvUrgency)
        fun bind(test: LabTest) {
            tvName.text = test.testName
            tvInstr.text = test.instructions
            tvInstr.visibility = if (test.instructions.isNotBlank()) View.VISIBLE else View.GONE
            tvUrgency.text = test.urgency
        }
    }

    class MedicineVH(view: View) : RecyclerView.ViewHolder(view) {
        private val tvDrug: TextView = view.findViewById(R.id.tvDrugName)
        private val tvDosage: TextView = view.findViewById(R.id.tvDosage)
        private val tvFreq: TextView = view.findViewById(R.id.tvFrequency)
        private val tvDuration: TextView = view.findViewById(R.id.tvDuration)
        private val tvQty: TextView = view.findViewById(R.id.tvQuantity)
        private val tvInstr: TextView = view.findViewById(R.id.tvMedInstructions)

        fun bind(med: Medicine) {
            val drug = if (med.brandName.isNotBlank()) "${med.drugName} (${med.brandName})" else med.drugName
            tvDrug.text = drug
            tvDosage.text = "${med.dosage} ${med.form}".trim()
            tvFreq.text = med.frequency
            tvDuration.text = med.duration
            tvQty.text = "Qty: ${med.quantity}".takeIf { med.quantity.isNotBlank() } ?: ""
            tvInstr.text = med.instructions
            tvInstr.visibility = if (med.instructions.isNotBlank()) View.VISIBLE else View.GONE
        }
    }

    class AdviceVH(view: View) : RecyclerView.ViewHolder(view) {
        private val tvFollowUp: TextView = view.findViewById(R.id.tvFollowUp)
        private val tvAdvice: TextView = view.findViewById(R.id.tvAdviceText)
        fun bind(followUp: String, advice: String) {
            tvFollowUp.text = if (followUp.isNotBlank()) "Follow-up: $followUp" else ""
            tvFollowUp.visibility = if (followUp.isNotBlank()) View.VISIBLE else View.GONE
            tvAdvice.text = advice
        }
    }
}
