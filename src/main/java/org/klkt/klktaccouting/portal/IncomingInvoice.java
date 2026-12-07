package org.klkt.klktaccouting.portal;

import java.math.BigDecimal;
import java.time.LocalDate;

public record IncomingInvoice(String seller, String buyer, String form, String series, String number,
                              LocalDate date, String partner, BigDecimal net, BigDecimal tax,
                              BigDecimal gross, String currency, com.fasterxml.jackson.databind.node.ArrayNode lines) {}
