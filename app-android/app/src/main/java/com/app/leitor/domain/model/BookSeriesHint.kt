package com.app.leitor.domain.model

/** Série (saga) de um livro e número de ordem (aceita 1.5 para contos), vinda dos metadados ou da IA. */
data class BookSeriesHint(val seriesName: String, val index: Float?)
