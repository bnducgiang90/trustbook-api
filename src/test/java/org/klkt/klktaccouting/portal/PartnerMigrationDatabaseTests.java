package org.klkt.klktaccouting.portal;

import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;

import java.nio.file.Files;
import java.nio.file.Path;
import java.sql.Connection;
import java.sql.SQLException;

import static org.junit.jupiter.api.Assertions.*;

/** FEAT-PARTNER-MERGE-01 step 2: conversion of the two old catalogues. Every test rolls its transaction back. */
@ScratchDatabaseTest
class PartnerMigrationDatabaseTests {
    private final String mst = PartnerTestDb.newMst();
    private Connection db;

    @BeforeEach void start() throws Exception {
        db = PartnerTestDb.open();
        PartnerTestDb.seedOldCatalogues(db, mst);
    }

    @AfterEach void finish() throws Exception {
        if (db == null) return;
        try (Connection connection = db) { connection.rollback(); }
    }

    private String one(String sql) throws SQLException {
        return PartnerTestDb.scalar(db, sql.replace("$mst", "'" + mst + "'"));
    }

    private void run(String sql) throws SQLException {
        PartnerTestDb.execute(db, sql.replace("$mst", "'" + mst + "'"));
    }

    private String migrate() throws SQLException {
        return one("select portal_v2.partner_migrate_v1($mst)::text");
    }

    private String partner(String source, String code) throws SQLException {
        return one("select coalesce(portal_v2.partner_resolve($mst,'" + source + "','" + code + "'),'-none-')");
    }

    private String name(String id) throws SQLException {
        return one("select ten_congty from public.tblkhachhang_nhacungcap where mst=$mst and id='" + id + "'");
    }

    private String ledger() throws SQLException {
        return one("""
            select concat_ws('#',
              (select md5(string_agg(t::text,'|' order by t::text)) from public.tblgiaodich_taikhoan t where mst=$mst),
              (select md5(string_agg(t::text,'|' order by t::text)) from public.tblchungtu_hdr t where mst=$mst),
              (select md5(string_agg(t::text,'|' order by t::text)) from public.tblchungtu_dtl_hachtoan t where mst=$mst),
              (select md5(string_agg(t::text,'|' order by t::text)) from public.tbldmkhachhang t where mst=$mst),
              (select md5(string_agg(t::text,'|' order by t::text)) from public.tbldmnhacungcap t where mst=$mst))""");
    }

    private String catalogue() throws SQLException {
        return one("""
            select concat_ws('#',
              (select md5(string_agg(t::text,'|' order by id)) from public.tblkhachhang_nhacungcap t where mst=$mst),
              (select md5(string_agg(t::text,'|' order by source,old_id)) from portal_v2.partner_alias t where mst=$mst),
              (select count(*) from portal_v2.partner_merge t where mst=$mst))""");
    }

    @Test void sharedCodeBecomesTwoPartnersAndEveryLineStillFindsItsOwn() throws Exception {
        String before = ledger();
        migrate();
        String anPhat = partner("customer", "5"), binhMinh = partner("supplier", "5");
        assertNotEquals(anPhat, binhMinh, "AC-01");
        assertTrue(anPhat.startsWith("DT") && binhMinh.startsWith("DT"), "both cards of a shared code get new codes");
        assertEquals("Công ty TNHH An Phát", name(anPhat));
        assertEquals("Công ty TNHH Bình Minh", name(binhMinh));

        // AC-02: TK 331 written by the purchase screen is a customer card, any other TK 331 line a supplier card.
        assertEquals("customer", one("select portal_v2.partner_source('331',true)"));
        assertEquals("supplier", one("select portal_v2.partner_source('3311',false)"));
        assertEquals("customer", one("select portal_v2.partner_source('131',false)"));

        String longCode = partner("supplier", "NHACUNGCAP-DAI-0001");
        assertTrue(longCode.length() <= 15 && longCode.startsWith("DT"));
        assertEquals("11", partner("customer", "11"), "a code used by one catalogue only is kept");
        assertEquals(before, ledger(), "no voucher, ledger or old catalogue row changes");
    }

    @Test void onlyAPairWithNothingInDoubtIsMergedByItself() throws Exception {
        assertEquals("{\"cards\": 10, \"merged_pairs\": 1}", migrate());
        assertEquals("7", partner("supplier", "9"), "AC-03: the supplier card points at the customer card");
        assertEquals("700000/900000/true/true", one("""
            select concat_ws('/',du_no,du_co_ncc,khach_hang::text,nha_cungcap::text)
            from public.tblkhachhang_nhacungcap where mst=$mst and id='7'"""), "openings of both sides stay apart");
        assertEquals("10", partner("supplier", "10"), "another address: two partners, only suggested");
        assertEquals("migration", one("select actor from portal_v2.partner_merge where mst=$mst and kept_id='7'"));
    }

    @Test void taxCodesAndUnknownCodesAreNeverGuessed() throws Exception {
        migrate();
        assertEquals("7", partner("customer", "2000000007"), "one unmerged partner carries the tax code");
        assertEquals("-none-", partner("customer", "2000000008"), "two partners carry it");
        assertEquals("-none-", partner("customer", "999"));
        assertEquals("-none-", one("select coalesce(portal_v2.partner_resolve($mst,'customer','-'),'-none-')"));
        assertEquals("0", one("""
            with line as (select distinct case when sohieutk like '131%' then 'customer' else 'supplier' end s, doituong c
                          from public.tblgiaodich_taikhoan where mst=$mst and doituong<>'' and left(sohieutk,3) in ('131','331'))
            select count(*) from line
            full join portal_v2.partner_resolve_set($mst,(select array_agg(s) from line),(select array_agg(c) from line)) r
              on r.source=line.s and r.code=line.c
            where r.partner_id is distinct from portal_v2.partner_resolve($mst,line.s,line.c)"""),
                "the set version and the single version agree");

        // Once both partners of a tax code are one, the tax code means that one again.
        run("select portal_v2.partner_merge_apply($mst,'8',array['10'],null,'test',gen_random_uuid(),null)");
        assertEquals("8", partner("customer", "2000000008"));
    }

    @Test void oldAndCurrentCodesAreNeverGivenAgain() throws Exception {
        migrate();
        for (String used : new String[]{"5", "7", "9", "NHACUNGCAP-DAI-0001", "DT00001"}) {
            assertEquals("t", one("select portal_v2.partner_code_taken($mst,'" + used + "')"), "AC-13: " + used);
        }
        assertEquals("f", one("select portal_v2.partner_code_taken($mst,'MOI')"));
    }

    @Test void runningAgainChangesNothingAndTakesInOnlyNewCards() throws Exception {
        migrate();
        String first = catalogue();
        assertEquals("{\"cards\": 0, \"merged_pairs\": 0}", migrate(), "AC-17");
        assertEquals(first, catalogue());

        // A card the old application added between the migration and its replacement.
        run("insert into public.tbldmkhachhang(mst,id,ten_congty,khach_hang,nha_cungcap) values ($mst,'20','Thêm muộn',true,false)");
        assertEquals("{\"cards\": 1, \"merged_pairs\": 0}", migrate());
        assertEquals("20", partner("customer", "20"));
    }

    @Test void foreignRowsInTheReusedTableStopTheConversion() throws Exception {
        var forgotten = assertThrows(SQLException.class, () -> run(
                "insert into public.tblkhachhang_nhacungcap(id,mst,ten_congty,khach_hang) values ('X',$mst,'Lạ',true)"));
        assertEquals("23502", forgotten.getSQLState(), "after the migration every write names its writer");
        db.rollback();
        // Before the first run the column may be empty: that is how somebody else's rows look.
        run("alter table public.tblkhachhang_nhacungcap alter column updated_by drop not null");
        run("insert into public.tblkhachhang_nhacungcap(id,mst,ten_congty,khach_hang) values ('X',$mst,'Lạ',true)");
        String script = Files.readString(Path.of("src/main/resources/db/portal-partner-v1.sql"));
        String guard = script.substring(script.indexOf("DO $$"), script.indexOf("END $$;", script.indexOf("DO $$")) + 7);
        var stopped = assertThrows(SQLException.class, () -> PartnerTestDb.execute(db, guard));
        assertTrue(stopped.getMessage().contains("không do phần mềm ghi"), stopped.getMessage());
    }

    @Test void noChainAndNoCycleCanBeStored() throws Exception {
        migrate();
        run("update public.tblkhachhang_nhacungcap set gop_vao='10' where mst=$mst and id='8'");
        run("update public.tblkhachhang_nhacungcap set gop_vao='8' where mst=$mst and id='10'");
        var cycle = assertThrows(SQLException.class, () -> run("set constraints all immediate"));
        assertEquals("V0409", cycle.getSQLState());
    }

    @Test void rollbackScriptCopiesBackWhatWasWrittenAfterTheMigration() throws Exception {
        migrate();
        String anPhat = partner("customer", "5");
        run("update public.tblkhachhang_nhacungcap set ten_congty='An Phát mới',updated_by='u1' where mst=$mst and id='" + anPhat + "'");
        run("""
            insert into public.tblkhachhang_nhacungcap(id,mst,ten_congty,khach_hang,nha_cungcap,du_no,du_co_ncc,updated_by)
            values ('DT00009',$mst,'Tạo sau chuyển đổi',true,true,1000,2000,'u1')""");
        run("set constraints all immediate"); // the script runs in a transaction of its own
        String script = Files.readString(Path.of("src/main/resources/db/rollback/portal-partner-v1-rollback.sql"))
                .replaceAll("(?m)^(BEGIN|COMMIT);\\s*$", "").replace(":\"app_role\"", "CURRENT_USER");
        PartnerTestDb.execute(db, script);

        assertEquals("An Phát mới", one("select ten_congty from public.tbldmkhachhang where mst=$mst and id='5'"));
        assertEquals("Công ty TNHH Bình Minh", one("select ten_congty from public.tbldmnhacungcap where mst=$mst and id='5'"),
                "the other company that shared code 5 is left alone");
        assertEquals("Tạo sau chuyển đổi/1000", one(
                "select concat_ws('/',ten_congty,du_no) from public.tbldmkhachhang where mst=$mst and id='DT00009'"));
        assertEquals("2000", one("select du_co::text from public.tbldmnhacungcap where mst=$mst and id='DT00009'"));
        // Run again, the migration must not take a copy for an old card: every old card of the unit has its alias.
        assertEquals("0", one("""
            select count(*) from (select 'customer' source, id from public.tbldmkhachhang where mst=$mst
                                  union all select 'supplier', id from public.tbldmnhacungcap where mst=$mst) c
            where not exists (select from portal_v2.partner_alias a where a.mst=$mst and a.source=c.source and a.old_id=c.id)"""));
        assertEquals("2", one("select count(*) from portal_v2.partner_alias where mst=$mst and old_id='DT00009' and partner_id='DT00009'"));
    }
}
