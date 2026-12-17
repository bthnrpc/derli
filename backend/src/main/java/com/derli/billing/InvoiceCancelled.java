package com.derli.billing;

/** Aynı transaction içinde yayınlanır; servis ve sözleşme modülleri kaynağı yeniden faturalanabilir yapar. */
public record InvoiceCancelled(Long invoiceId) {}
