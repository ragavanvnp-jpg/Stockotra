function asciiSafe(str) {
  return String(str ?? "")
    .replace(/[^\x20-\x7E]/g, " ")
    .replace(/\\/g, "\\\\")
    .replace(/\(/g, "\\(")
    .replace(/\)/g, "\\)");
}

function fmtMoney(amount, currency) {
  const cur = String(currency || "AED").toUpperCase();
  const num = Number(amount || 0);
  return `${cur} ${num.toFixed(2)}`;
}

function fmtEpochDate(epochMs, timeZone, dateFormat = "yyyy-MM-dd") {
  if (!epochMs || Number(epochMs) <= 0) return "-";
  try {
    const dt = new Date(Number(epochMs));
    const parts = new Intl.DateTimeFormat("en-GB", {
      timeZone: timeZone || "UTC",
      year: "numeric",
      month: "2-digit",
      day: "2-digit",
    }).formatToParts(dt);
    const map = {};
    parts.forEach((p) => { map[p.type] = p.value; });
    const y = map.year || "2026";
    const m = map.month || "01";
    const d = map.day || "01";
    if (dateFormat === "dd/MM/yyyy") return `${d}/${m}/${y}`;
    if (dateFormat === "MM/dd/yyyy") return `${m}/${d}/${y}`;
    if (dateFormat === "dd.MM.yyyy") return `${d}.${m}.${y}`;
    return `${y}-${m}-${d}`;
  } catch (_) {
    return new Date(Number(epochMs)).toISOString().slice(0, 10);
  }
}

export function buildSubscriptionInvoicePdfBytes(invoice, company) {
  const cur = invoice.currencyCode || company?.currencyCode || "AED";
  const countryCode = invoice.countryCode || company?.countryCode || "AE";
  const tz = company?.timeZoneId || "UTC";
  const dateFmt = company?.dateFormat || "yyyy-MM-dd";
  const isLifetime = Boolean(invoice.lifetimeAccess || invoice.billingCycle === "LIFETIME");
  const isRefund = invoice.verificationStatus === "REFUNDED" || invoice.paymentType === "CREDIT_NOTE";

  const subtotal = invoice.subtotalAmount ?? invoice.subtotalAed ?? 0;
  const taxAmt = invoice.taxAmount ?? invoice.vatAmountAed ?? 0;
  const total = invoice.totalAmount ?? invoice.totalAed ?? 0;
  const taxLabel = invoice.taxLabel || `${countryCode} Tax (${Number(invoice.vatRatePercent ?? 0)}%)`;
  const heading = isRefund
    ? `CREDIT NOTE / REFUND RECEIPT (${countryCode})`
    : (countryCode === "IN"
      ? "INDIA GST TAX INVOICE"
      : (countryCode === "AE"
        ? "UAE VAT TAX INVOICE"
        : (countryCode === "GB" ? "UK VAT TAX INVOICE" : `TAX INVOICE (${countryCode})`)));

  const ops = [];
  // Royal Navy top banner
  ops.push("0.125 0.149 0.302 rg 36 742 523 64 re f");
  ops.push("1 1 1 rg BT /F2 17 Tf 52 782 Td (STOCKORA GLOBAL SAAS) Tj ET");
  ops.push(`0.388 0.773 0.855 rg BT /F2 11 Tf 52 762 Td (${asciiSafe(heading)}) Tj ET`);
  ops.push(`1 1 1 rg BT /F1 9.5 Tf 385 782 Td (Invoice #: ${asciiSafe(invoice.invoiceNumber || invoice.id)}) Tj ET`);
  ops.push(`1 1 1 rg BT /F1 9.5 Tf 385 766 Td (Status: ${asciiSafe(invoice.verificationStatus || "VERIFIED")}) Tj ET`);
  ops.push(`0.835 0.851 0.922 rg BT /F1 8.5 Tf 385 752 Td (Issued: ${asciiSafe(fmtEpochDate(invoice.issuedAtEpochMs, tz, dateFmt))}) Tj ET`);

  let y = 718;
  const drawLine = (label, value, bold = false) => {
    const font = bold ? "/F2" : "/F1";
    ops.push(`0.125 0.149 0.302 rg BT ${font} 9.5 Tf 42 ${y} Td (${asciiSafe(label)}) Tj ET`);
    ops.push(`0.20 0.23 0.35 rg BT ${font} 9.5 Tf 205 ${y} Td (${asciiSafe(value)}) Tj ET`);
    y -= 17;
  };

  drawLine("Billed To Company:", invoice.billingName || invoice.companyName || company?.name || "-", true);
  if (invoice.billingAddress || company?.companyAddress) {
    drawLine("Billing Address:", String(invoice.billingAddress || company.companyAddress).slice(0, 70));
  }
  if (invoice.customerTaxId || company?.vatNumber) {
    drawLine("Tax / VAT / GST ID:", invoice.customerTaxId || company.vatNumber);
  }
  drawLine("Country & Currency:", `${countryCode} • ${cur} (${tz})`);
  drawLine("Subscription Plan:", `${invoice.planTitle || invoice.billingCycle} (${invoice.paymentType || "ONE_TIME"})`, true);
  drawLine("Billing Period Start:", fmtEpochDate(invoice.periodStartEpochMs, tz, dateFmt));
  drawLine("Access Expiry Date:", isLifetime ? "Never Expires (Lifetime Access)" : fmtEpochDate(invoice.periodExpiryEpochMs, tz, dateFmt), true);
  drawLine("Payment Gateway:", `${invoice.paymentProvider || "STRIPE"}${invoice.paymentReference ? ` • Ref: ${invoice.paymentReference}` : ""}`);
  if (invoice.promoCode) {
    drawLine("Promo Applied:", `${invoice.promoCode} (-${fmtMoney(invoice.discountAmount || 0, cur)})`);
  }

  y -= 8;
  ops.push(`0.882 0.898 0.941 RG 1 w 40 ${y + 6} m 555 ${y + 6} l S`);
  y -= 12;

  ops.push(`0.125 0.149 0.302 rg BT /F2 11 Tf 42 ${y} Td (TAX & AMOUNT BREAKDOWN (${asciiSafe(invoice.taxRuleCode || countryCode)})) Tj ET`);
  y -= 18;
  drawLine("Subtotal (Excl. Tax):", fmtMoney(subtotal, cur));

  const components = Array.isArray(invoice.taxComponents) && invoice.taxComponents.length
    ? invoice.taxComponents
    : [{ name: taxLabel, ratePercent: invoice.vatRatePercent ?? 0, amount: taxAmt }];
  components.forEach((comp) => {
    drawLine(`${comp.name || "Tax"} (${Number(comp.ratePercent ?? 0)}%):`, fmtMoney(comp.amount ?? taxAmt, cur));
  });

  if (Number(invoice.discountAmount || 0) > 0) {
    drawLine("Discount:", `-${fmtMoney(invoice.discountAmount, cur)}`);
  }
  drawLine(isRefund ? "Total Refunded:" : "Total Paid / Payable:", fmtMoney(total, cur), true);

  y -= 10;
  ops.push(`0.882 0.898 0.941 RG 1 w 40 ${y + 6} m 555 ${y + 6} l S`);
  y -= 12;
  ops.push(`0.125 0.149 0.302 rg BT /F2 10 Tf 42 ${y} Td (INCLUDED CORE FEATURES) Tj ET`);
  y -= 16;
  const feats = Array.isArray(invoice.includedFeatures) && invoice.includedFeatures.length
    ? invoice.includedFeatures
    : ["Manual Stock Entry", "QR Code Scanning", "Inventory Management", "Sales & Purchase Management", "Customer Management", "Business Reports"];
  feats.forEach((f, idx) => {
    ops.push(`0.25 0.29 0.42 rg BT /F1 9 Tf 50 ${y} Td (${idx + 1}. ${asciiSafe(f)}) Tj ET`);
    y -= 14;
  });

  ops.push(`0.35 0.38 0.48 rg BT /F1 8 Tf 42 54 Td (Generated electronically by STOCKORA SaaS Billing Engine. Verified server receipt: ${asciiSafe(invoice.paymentReference || invoice.invoiceNumber)}) Tj ET`);

  const streamBody = ops.join("\n") + "\n";
  const objs = [
    "1 0 obj << /Type /Catalog /Pages 2 0 R >> endobj\n",
    "2 0 obj << /Type /Pages /Kids [3 0 R] /Count 1 >> endobj\n",
    "3 0 obj << /Type /Page /Parent 2 0 R /MediaBox [0 0 595 842] /Contents 4 0 R /Resources << /Font << /F1 5 0 R /F2 6 0 R >> >> >> endobj\n",
    `4 0 obj << /Length ${streamBody.length} >>\nstream\n${streamBody}endstream\nendobj\n`,
    "5 0 obj << /Type /Font /Subtype /Type1 /BaseFont /Helvetica >> endobj\n",
    "6 0 obj << /Type /Font /Subtype /Type1 /BaseFont /Helvetica-Bold >> endobj\n",
  ];

  let out = "%PDF-1.4\n";
  const offsets = [];
  for (const obj of objs) {
    offsets.push(out.length);
    out += obj;
  }
  const xrefOff = out.length;
  out += `xref\n0 ${objs.length + 1}\n0000000000 65535 f \n`;
  for (const off of offsets) {
    out += `${String(off).padStart(10, "0")} 00000 n \n`;
  }
  out += `trailer << /Size ${objs.length + 1} /Root 1 0 R >>\nstartxref\n${xrefOff}\n%%EOF\n`;
  return new TextEncoder().encode(out);
}

export function downloadSubscriptionInvoicePdf(invoice, company) {
  const bytes = buildSubscriptionInvoicePdfBytes(invoice, company);
  const blob = new Blob([bytes], { type: "application/pdf" });
  const url = URL.createObjectURL(blob);
  const a = document.createElement("a");
  const safeNum = String(invoice.invoiceNumber || invoice.id || "invoice").replace(/[^a-zA-Z0-9_-]/g, "_");
  a.href = url;
  a.download = `stockora-${safeNum}.pdf`;
  a.click();
  setTimeout(() => URL.revokeObjectURL(url), 1500);
}
