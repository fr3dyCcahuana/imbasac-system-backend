package com.paulfernandosr.possystembackend.purchase.domain.model;

import java.math.BigDecimal;

public record SerialRecoveryState(BigDecimal stockOnHand, long identifiedPhysicalUnits,
                                  long inboundMovements, BigDecimal inboundQuantity,
                                  long laterOutboundMovements, long lineEditMovements) {}
