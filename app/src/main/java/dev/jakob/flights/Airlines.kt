package dev.jakob.flights

/**
 * Flight numbers on tickets use two-letter IATA airline codes (LH 726), but
 * aircraft broadcast ICAO callsigns (DLH726). This maps the common ones so
 * either can be typed into the search.
 */
object Airlines {
    val iataToIcao: Map<String, String> = mapOf(
        // Europe
        "LH" to "DLH", "EW" to "EWG", "4U" to "GWI", "LX" to "SWR", "OS" to "AUA", "SN" to "BEL",
        "EN" to "DLA", "WK" to "EDW", "DE" to "CFG", "X3" to "TUI", "BA" to "BAW", "VS" to "VIR",
        "U2" to "EZY", "EC" to "EJU", "DS" to "EZS", "FR" to "RYR", "RK" to "RUK", "W6" to "WZZ",
        "W4" to "WMT", "AF" to "AFR", "KL" to "KLM", "HV" to "TRA", "TO" to "TVF", "IB" to "IBE",
        "VY" to "VLG", "UX" to "AEA", "I2" to "IBS", "TP" to "TAP", "AZ" to "ITY", "SK" to "SAS",
        "AY" to "FIN", "DY" to "NOZ", "D8" to "NSZ", "LO" to "LOT", "OK" to "CSA", "RO" to "ROT",
        "A3" to "AEE", "TK" to "THY", "PC" to "PGT", "BT" to "BTI", "EI" to "EIN", "FI" to "ICE",
        "JU" to "ASL", "OU" to "CTN", "LS" to "EXS", "BY" to "TOM", "MT" to "TCX", "XQ" to "SXS",
        "V7" to "VOE", "LG" to "LGL", "HG" to "NLY", "BE" to "BEE", "PS" to "AUI",
        // Middle East / Africa
        "EK" to "UAE", "QR" to "QTR", "EY" to "ETD", "SV" to "SVA", "GF" to "GFA", "WY" to "OMA",
        "RJ" to "RJA", "LY" to "ELY", "MS" to "MSR", "ET" to "ETH", "KQ" to "KQA", "SA" to "SAA",
        "AT" to "RAM", "FZ" to "FDB", "G9" to "ABY", "J9" to "JZR", "XY" to "KNE",
        // Americas
        "AA" to "AAL", "DL" to "DAL", "UA" to "UAL", "WN" to "SWA", "AS" to "ASA", "B6" to "JBU",
        "NK" to "NKS", "F9" to "FFT", "AC" to "ACA", "WS" to "WJA", "AM" to "AMX", "LA" to "LAN",
        "AV" to "AVA", "CM" to "CMP", "G3" to "GLO", "AD" to "AZU", "AR" to "ARG",
        "FX" to "FDX", "5X" to "UPS",
        // Asia / Pacific
        "SQ" to "SIA", "CX" to "CPA", "JL" to "JAL", "NH" to "ANA", "KE" to "KAL", "OZ" to "AAR",
        "CA" to "CCA", "MU" to "CES", "CZ" to "CSN", "HU" to "CHH", "CI" to "CAL", "BR" to "EVA",
        "TG" to "THA", "MH" to "MAS", "GA" to "GIA", "PR" to "PAL", "VN" to "HVN", "AI" to "AIC",
        "6E" to "IGO", "UK" to "VTI", "QF" to "QFA", "VA" to "VOZ", "NZ" to "ANZ", "PK" to "PIA",
        "UL" to "ALK", "KC" to "KZR", "HY" to "UZB", "SU" to "AFL",
        // Cargo seen over Europe
        "CV" to "CLX", "QY" to "BCS", "3S" to "BOX", "LD" to "AHK",
    )
}
