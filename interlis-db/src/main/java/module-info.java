module guru.interlis.db {
    requires java.sql;
    requires guru.interlis.datasets;
    requires guru.interlis.repository;
    requires com.google.gson;
    requires guru.interlis.compiler;
    requires guru.interlis.model;
    requires guru.interlis.transfer;
    requires guru.interlis.xtf;
    requires guru.interlis.validation;
    requires guru.interlis.validation.host;
    requires guru.interlis.validation.jts;
    requires static org.xerial.sqlitejdbc;
}
