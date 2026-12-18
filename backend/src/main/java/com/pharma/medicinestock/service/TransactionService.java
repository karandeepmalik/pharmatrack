package com.pharma.medicinestock.service;

import com.pharma.medicinestock.dto.ApprovalRequest;
import com.pharma.medicinestock.dto.BulkApprovalRequest;
import com.pharma.medicinestock.dto.BulkApprovalResult;
import com.pharma.medicinestock.dto.TransactionRequest;
import com.pharma.medicinestock.dto.TransactionResponse;
import com.pharma.medicinestock.entity.AuditLog;
import com.pharma.medicinestock.entity.MedicineStock;
import com.pharma.medicinestock.entity.Medicine;
import com.pharma.medicinestock.entity.Transaction;
import com.pharma.medicinestock.entity.Transaction.TransactionStatus;
import com.pharma.medicinestock.entity.User;
import com.pharma.medicinestock.exception.InsufficientMedicineStockException;
import com.pharma.medicinestock.exception.InvalidStateTransitionException;
import com.pharma.medicinestock.exception.ResourceNotFoundException;
import com.pharma.medicinestock.entity.TransactionScreenshot;
import com.pharma.medicinestock.mapper.TransactionMapper;
import com.pharma.medicinestock.repository.MedicineStockRepository;
import com.pharma.medicinestock.repository.MedicineRepository;
import com.pharma.medicinestock.repository.TransactionRepository;
import com.pharma.medicinestock.repository.TransactionScreenshotRepository;
import com.pharma.medicinestock.repository.UserRepository;
import com.pharma.medicinestock.util.QuantityUtil;
import org.springframework.data.domain.Page;
import org.springframework.data.domain.PageImpl;
import org.springframework.data.domain.PageRequest;
import org.springframework.security.access.AccessDeniedException;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.math.BigDecimal;
import java.time.LocalDate;
import java.time.LocalDateTime;
import java.time.ZoneId;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;

@Service
public class TransactionService {

    private final TransactionRepository transactionRepository;
    private final TransactionScreenshotRepository screenshotRepository;
    private final UserRepository userRepository;
    private final MedicineRepository medicineRepository;
    private final MedicineStockRepository medicineStockRepository;
    private final CurrentStockCalculator currentStockCalculator;
    private final TransactionMapper transactionMapper;
    private final AuditLogService auditLogService;
    private final NegativeStockAuditor negativeStockAuditor;

    public TransactionService(TransactionRepository transactionRepository,
                              TransactionScreenshotRepository screenshotRepository,
                              UserRepository userRepository,
                              MedicineRepository medicineRepository,
                              MedicineStockRepository medicineStockRepository,
                              CurrentStockCalculator currentStockCalculator,
                              TransactionMapper transactionMapper,
                              AuditLogService auditLogService,
                              NegativeStockAuditor negativeStockAuditor) {
        this.transactionRepository = transactionRepository;
        this.screenshotRepository = screenshotRepository;
        this.userRepository = userRepository;
        this.medicineRepository = medicineRepository;
        this.medicineStockRepository = medicineStockRepository;
        this.currentStockCalculator = currentStockCalculator;
        this.transactionMapper = transactionMapper;
        this.auditLogService = auditLogService;
        this.negativeStockAuditor = negativeStockAuditor;
    }

    @Transactional
    public TransactionResponse submit(TransactionRequest req, String username) {
        return submit(req, username, username);
    }

    /**
     * @param username            whose stock the dispatch deducts from and who it's recorded as
     *                            submitted by
     * @param performedByUsername who actually initiated it, for the audit trail — the same as
     *                            {@code username} for a self-submission, the admin for
     *                            {@link #submitForUser}
     */
    private TransactionResponse submit(TransactionRequest req, String username, String performedByUsername) {
        // A retried submission (same client-generated key as an attempt that already landed —
        // e.g. the client never saw the response because the app was backgrounded mid-request)
        // replays the original result instead of deducting stock and creating a second record.
        if (req.getIdempotencyKey() != null && !req.getIdempotencyKey().isBlank()) {
            Optional<Transaction> existing = transactionRepository.findByIdempotencyKey(req.getIdempotencyKey());
            if (existing.isPresent()) {
                return transactionMapper.toResponse(existing.get());
            }
        }
        validateNotes(req.getNotes());
        validateSubmittedDate(req.getSubmittedDate());
        validateQuantity(req.getQuantity());
        if (req.getPricePerUnit() != null) validatePricePerUnit(req.getPricePerUnit());
        req.setQuantity(QuantityUtil.round(req.getQuantity()));
        User user = findUserByUsername(username);
        Medicine medicine = findMedicineById(req.getMedicineId());

        MedicineStock.MedicineStockType invType = resolveMedicineStockType(req.getMedicineStockType());
        MedicineStock medicineStock = findMedicineStockByType(user.getId(), medicine.getId(), invType);

        // Validate against forward-reconstructed settled stock (same algorithm ReportService uses
        // for historical reports) rather than the raw medicineStock.quantity field, which can drift
        // from the true adjustment/transaction ledger and include not-yet-arrived in-transit stock.
        BigDecimal settledQty = currentStockCalculator.settledQuantity(user.getId(), medicine.getId(), invType);
        if (settledQty.compareTo(req.getQuantity()) < 0) {
            throw new InsufficientMedicineStockException(settledQty, req.getQuantity());
        }
        medicineStock.setQuantity(medicineStock.getQuantity().subtract(req.getQuantity()));
        medicineStockRepository.save(medicineStock);

        LocalDateTime submittedAt = req.getSubmittedDate() != null
                ? req.getSubmittedDate().atStartOfDay()
                : null; // @PrePersist will default to now()

        Transaction saved = transactionRepository.save(Transaction.builder()
                .submittedBy(user).medicine(medicine).quantity(req.getQuantity())
                .status(TransactionStatus.PENDING).notes(req.getNotes())
                .pricePerUnit(req.getPricePerUnit())
                .medicineStockType(invType)
                .submittedAt(submittedAt)
                .idempotencyKey(req.getIdempotencyKey())
                .paymentStatus(resolvePaymentStatus(req.getPaymentStatus()))
                .build());

        List<String> dataList = req.getPaymentScreenshots();
        List<String> mimeList = req.getPaymentScreenshotTypes();
        for (int i = 0; i < dataList.size(); i++) {
            screenshotRepository.save(TransactionScreenshot.builder()
                    .transaction(saved)
                    .data(dataList.get(i))
                    .mimeType(mimeList.get(i))
                    .displayOrder(i)
                    .build());
        }

        User performedBy = username.equals(performedByUsername)
                ? user : userRepository.findByUsername(performedByUsername).orElse(null);
        auditLogService.record(AuditLog.EntityType.TRANSACTION, saved.getId(), AuditLog.Action.CREATE,
                user, medicine, performedBy,
                null, auditLogService.snapshotTransaction(saved, dataList.size()));

        return transactionMapper.toResponse(saved);
    }

    /**
     * Admin "Add User Dispatches" — submits a dispatch on behalf of a selected user rather than
     * the authenticated caller. Deliberately a thin wrapper around {@link #submit}, not a
     * parallel implementation: the resulting transaction is PENDING, deducts from the target
     * user's own settled stock, and shows up in that user's own dispatch history exactly as if
     * they had submitted it themselves — admin involvement here is only about who initiated it,
     * not a different approval path. Same "admin can't hold medicine stock" guard as the
     * reassignment path in {@link #updateTransaction}.
     */
    @Transactional
    public TransactionResponse submitForUser(TransactionRequest req, Long targetUserId, String performedByUsername) {
        User targetUser = userRepository.findById(targetUserId)
                .orElseThrow(() -> new ResourceNotFoundException("User", targetUserId));
        if (targetUser.getRole() == User.Role.ADMIN) {
            throw new IllegalArgumentException("Admin user cannot hold medicine stock");
        }
        return submit(req, targetUser.getUsername(), performedByUsername);
    }

    @Transactional(readOnly = true)
    public Page<TransactionResponse> getAllPaged(String status, int page, int size) {
        PageRequest pageable = PageRequest.of(page, size);
        Page<Long> idPage;
        if (status == null || "ALL".equalsIgnoreCase(status)) {
            idPage = transactionRepository.findAllIds(pageable);
        } else {
            TransactionStatus txStatus = TransactionStatus.valueOf(status.toUpperCase());
            idPage = transactionRepository.findIdsByStatus(txStatus, pageable);
        }
        List<Long> ids = idPage.getContent();
        if (ids.isEmpty()) {
            return new PageImpl<>(List.of(), pageable, idPage.getTotalElements());
        }
        List<Transaction> txList = orderByIds(transactionRepository.findByIdsWithDetails(ids), ids);
        List<TransactionResponse> content = txList.stream().map(transactionMapper::toResponse).toList();
        return new PageImpl<>(content, pageable, idPage.getTotalElements());
    }

    @Transactional(readOnly = true)
    public Page<TransactionResponse> getByUserPaged(String username, int page, int size,
                                                      String status, List<Long> medicineIds, String notes) {
        User user = findUserByUsername(username);
        PageRequest pageable = PageRequest.of(page, size);

        TransactionStatus txStatus = (status == null || "ALL".equalsIgnoreCase(status))
                ? null : TransactionStatus.valueOf(status.toUpperCase());
        // Built as a complete LIKE pattern here, not passed raw — see searchMyHistory's Javadoc
        // for why binding a raw substring through LOWER(CONCAT(...)) at the SQL level breaks on
        // Postgres.
        String notesPattern = (notes == null || notes.isBlank())
                ? null : "%" + notes.trim().toLowerCase() + "%";
        List<Long> ids = medicineIds == null ? List.of() : medicineIds;

        Page<Transaction> txPage = transactionRepository.searchMyHistory(
                user, txStatus, ids.isEmpty(), ids, notesPattern, pageable);
        return txPage.map(transactionMapper::toResponse);
    }

    /**
     * findByIdsWithDetails() has its own fixed ORDER BY that has nothing to do with the
     * page's intended order (which comes from whichever id-lookup query produced {@code ids}) —
     * re-sort the fetched entities to match {@code ids} instead of trusting the two queries'
     * ORDER BY clauses to happen to agree.
     */
    private List<Transaction> orderByIds(List<Transaction> txList, List<Long> ids) {
        Map<Long, Transaction> byId = new LinkedHashMap<>();
        for (Transaction t : txList) byId.put(t.getId(), t);
        return ids.stream().map(byId::get).filter(java.util.Objects::nonNull).toList();
    }

    /** Shared status/username/stockType/paymentStatus/notes normalization for getHistory and
     *  getHistoryTotalQuantity — both must filter identically or the displayed total quantity
     *  would silently disagree with what the results table actually shows. Every list is
     *  normalized to non-null (possibly empty) — never null — to match the empty-flag/list-pair
     *  convention searchHistory's Javadoc explains (Hibernate can't bind null to an IN-clause
     *  List parameter the way it can a scalar one). "ALL"/blank/missing entries are dropped
     *  rather than causing the whole list to mean "no filter", so a multi-select that mixes a
     *  stray blank with real values still filters correctly. */
    private record HistoryFilters(List<TransactionStatus> statuses, List<String> usernames,
                                   List<MedicineStock.MedicineStockType> stockTypes,
                                   List<Transaction.PaymentStatus> paymentStatuses, String notesPattern) {}

    private HistoryFilters normalizeHistoryFilters(List<String> statuses, List<String> usernames,
                                                    List<String> medicineStockTypes,
                                                    List<String> paymentStatuses, String notes) {
        List<TransactionStatus> txStatuses = normalizeEnumList(statuses, TransactionStatus::valueOf);
        List<String> usernameFilters = normalizeStringList(usernames);
        // Unlike resolveMedicineStockType() (used at submission time, where a bucket is always
        // implied), an empty filter here means "don't filter by stock type at all" — it must
        // never silently default to REGULAR_MEDICINE_STOCK, or admin-bucket records would vanish
        // from an unfiltered search.
        List<MedicineStock.MedicineStockType> stockTypeFilters =
                normalizeEnumList(medicineStockTypes, MedicineStock.MedicineStockType::valueOf);
        // Same "empty means no filter" rule as stock type above — must never silently default
        // to PAID, or UNPAID/PARTIAL_PAYMENT records would vanish from an unfiltered search.
        List<Transaction.PaymentStatus> paymentStatusFilters =
                normalizeEnumList(paymentStatuses, Transaction.PaymentStatus::valueOf);
        // Built as a complete LIKE pattern here, not passed raw — see searchHistory's Javadoc for
        // why binding a raw substring through LOWER(CONCAT(...)) at the SQL level breaks on Postgres.
        String notesPattern = (notes == null || notes.isBlank())
                ? null : "%" + notes.trim().toLowerCase() + "%";
        return new HistoryFilters(txStatuses, usernameFilters, stockTypeFilters, paymentStatusFilters, notesPattern);
    }

    private List<String> normalizeStringList(List<String> values) {
        if (values == null) return List.of();
        return values.stream()
                .filter(v -> v != null && !v.isBlank() && !"ALL".equalsIgnoreCase(v))
                .toList();
    }

    private <E> List<E> normalizeEnumList(List<String> values, java.util.function.Function<String, E> parse) {
        if (values == null) return List.of();
        return values.stream()
                .filter(v -> v != null && !v.isBlank() && !"ALL".equalsIgnoreCase(v))
                .map(v -> parse.apply(v.toUpperCase()))
                .toList();
    }

    private List<Long> normalizeIdList(List<Long> values) {
        return values == null ? List.of() : values;
    }

    @Transactional(readOnly = true)
    public Page<TransactionResponse> getHistory(LocalDate from, LocalDate to, List<String> status, int page, int size,
                                                 List<String> username, List<Long> medicineId, String notes,
                                                 List<String> medicineStockType, List<String> paymentStatus) {
        LocalDateTime start = from.atStartOfDay();
        LocalDateTime end   = to.plusDays(1).atStartOfDay();
        PageRequest pageable = PageRequest.of(page, size);
        HistoryFilters f = normalizeHistoryFilters(status, username, medicineStockType, paymentStatus, notes);
        List<Long> medicineIds = normalizeIdList(medicineId);

        Page<Transaction> txPage = transactionRepository.searchHistory(
                start, end,
                f.statuses().isEmpty(), f.statuses(),
                f.usernames().isEmpty(), f.usernames(),
                medicineIds.isEmpty(), medicineIds,
                f.stockTypes().isEmpty(), f.stockTypes(),
                f.paymentStatuses().isEmpty(), f.paymentStatuses(),
                f.notesPattern(), pageable);
        return txPage.map(transactionMapper::toResponse);
    }

    /** Sum of quantity across the full server-side matching set for getHistory's filters — not
     *  just whatever page has been scroll-loaded. Backs the "Total Quantity" figure on View Past
     *  Medicine Dispatches. */
    @Transactional(readOnly = true)
    public BigDecimal getHistoryTotalQuantity(LocalDate from, LocalDate to, List<String> status,
                                               List<String> username, List<Long> medicineId, String notes,
                                               List<String> medicineStockType, List<String> paymentStatus) {
        LocalDateTime start = from.atStartOfDay();
        LocalDateTime end   = to.plusDays(1).atStartOfDay();
        HistoryFilters f = normalizeHistoryFilters(status, username, medicineStockType, paymentStatus, notes);
        List<Long> medicineIds = normalizeIdList(medicineId);

        return transactionRepository.sumQuantityForHistory(
                start, end,
                f.statuses().isEmpty(), f.statuses(),
                f.usernames().isEmpty(), f.usernames(),
                medicineIds.isEmpty(), medicineIds,
                f.stockTypes().isEmpty(), f.stockTypes(),
                f.paymentStatuses().isEmpty(), f.paymentStatuses(),
                f.notesPattern());
    }

    @Transactional
    public TransactionResponse approve(Long id, ApprovalRequest req, String adminUsername) {
        Transaction tx = transactionRepository.findById(id)
                .orElseThrow(() -> new ResourceNotFoundException("Transaction", id));

        if (tx.getStatus() != TransactionStatus.PENDING) {
            throw new InvalidStateTransitionException(
                    tx.getStatus().name(), req.isApproved() ? "approve" : "reject");
        }
        User admin = findUserByUsername(adminUsername);
        String oldSnapshot = auditLogService.snapshotTransaction(tx);
        if (req.isApproved()) {
            tx.setStatus(TransactionStatus.APPROVED);
            if (req.getNewPrice() != null) {
                Medicine m = tx.getMedicine();
                m.setPrice(req.getNewPrice());
                medicineRepository.save(m);
            }
        } else {
            tx.setStatus(TransactionStatus.REJECTED);
            MedicineStock.MedicineStockType rollbackType = tx.getMedicineStockType() != null
                    ? tx.getMedicineStockType()
                    : MedicineStock.MedicineStockType.REGULAR_MEDICINE_STOCK;
            MedicineStock inv = findMedicineStockByType(tx.getSubmittedBy().getId(), tx.getMedicine().getId(), rollbackType);
            inv.setQuantity(inv.getQuantity().add(tx.getQuantity()));
            medicineStockRepository.save(inv);
        }
        tx.setApprovedBy(admin);
        tx.setApprovedAt(LocalDateTime.now(ZoneId.of("Asia/Kolkata")));
        Transaction saved = transactionRepository.save(tx);
        // Approve/reject is a status edit on the record, so it's logged as an UPDATE with the
        // before/after status visible in the snapshots, same as an admin field edit.
        auditLogService.record(AuditLog.EntityType.TRANSACTION, saved.getId(), AuditLog.Action.UPDATE,
                saved.getSubmittedBy(), saved.getMedicine(), admin,
                oldSnapshot, auditLogService.snapshotTransaction(saved));
        return transactionMapper.toResponse(saved);
    }

    /**
     * Approves or rejects several PENDING records in one call (Review Adjustments'
     * "Approve Selected" / "Reject Selected" — the only way to act on a dispatch now that the
     * per-card decision buttons are gone, even for a single record). {@code request.approved}
     * applies to the whole batch; each item is still processed independently via {@link #approve}
     * — a status-transition race (another admin already acted on one of them) or a stale/deleted
     * id fails only that item, never the whole batch, since an admin selecting 10 records would
     * not expect 9 good ones to be thrown away because the 10th had already been acted on
     * elsewhere. The whole method still runs as one transaction: everything committed by
     * individually-caught business exceptions here is a clean pre-mutation throw (checked before
     * any entity write — see {@link #approve}), so there is nothing partial left to roll back.
     */
    @Transactional
    public List<BulkApprovalResult> approveBulk(BulkApprovalRequest request, String adminUsername) {
        List<BulkApprovalResult> results = new ArrayList<>();
        for (BulkApprovalRequest.Item item : request.getItems()) {
            try {
                ApprovalRequest req = new ApprovalRequest();
                req.setApproved(request.getApproved());
                req.setNewPrice(item.getNewPrice());
                approve(item.getId(), req, adminUsername);
                results.add(BulkApprovalResult.success(item.getId()));
            } catch (ResourceNotFoundException | InvalidStateTransitionException e) {
                results.add(BulkApprovalResult.failure(item.getId(), e.getMessage()));
            }
        }
        return results;
    }

    @Transactional
    public void deleteTransaction(Long id, String performedByUsername) {
        Transaction tx = transactionRepository.findById(id)
                .orElseThrow(() -> new ResourceNotFoundException("Transaction", id));

        if (tx.getStatus() == TransactionStatus.PENDING || tx.getStatus() == TransactionStatus.APPROVED) {
            MedicineStock.MedicineStockType rollbackType = tx.getMedicineStockType() != null
                    ? tx.getMedicineStockType()
                    : MedicineStock.MedicineStockType.REGULAR_MEDICINE_STOCK;
            MedicineStock inv = findMedicineStockByType(
                    tx.getSubmittedBy().getId(), tx.getMedicine().getId(), rollbackType);
            inv.setQuantity(inv.getQuantity().add(tx.getQuantity()));
            medicineStockRepository.save(inv);
        }
        recordDelete(tx, userRepository.findByUsername(performedByUsername).orElse(null));
        transactionRepository.delete(tx);
    }

    /** Snapshot + log a dispatch deletion — call BEFORE deleting, while the entity is intact. */
    private void recordDelete(Transaction tx, User performedBy) {
        auditLogService.record(AuditLog.EntityType.TRANSACTION, tx.getId(), AuditLog.Action.DELETE,
                tx.getSubmittedBy(), tx.getMedicine(), performedBy,
                auditLogService.snapshotTransaction(tx), null);
    }

    /**
     * Lets a user delete their own dispatch record while it's still PENDING (i.e. before an
     * admin has acted on it). Restores the medicine stock that was deducted at submission time.
     */
    @Transactional
    public void deleteOwnPending(Long id, String username) {
        Transaction tx = transactionRepository.findById(id)
                .orElseThrow(() -> new ResourceNotFoundException("Transaction", id));

        User user = findUserByUsername(username);
        if (!tx.getSubmittedBy().getId().equals(user.getId())) {
            throw new AccessDeniedException("You can only delete your own dispatch records");
        }
        if (tx.getStatus() != TransactionStatus.PENDING) {
            throw new InvalidStateTransitionException(tx.getStatus().name(), "delete");
        }

        MedicineStock.MedicineStockType rollbackType = tx.getMedicineStockType() != null
                ? tx.getMedicineStockType() : MedicineStock.MedicineStockType.REGULAR_MEDICINE_STOCK;
        MedicineStock inv = findMedicineStockByType(
                tx.getSubmittedBy().getId(), tx.getMedicine().getId(), rollbackType);
        inv.setQuantity(inv.getQuantity().add(tx.getQuantity()));
        medicineStockRepository.save(inv);

        recordDelete(tx, user);
        transactionRepository.delete(tx);
    }

    /**
     * Admin edit of a past dispatch record. Every field is correctable after the fact,
     * including on an already-APPROVED record — {@code notes} is always required regardless
     * of what else changed, since it's this endpoint's only audit trail for a quantity/stock-type
     * change (unlike {@code /medicine-stock/adjust}, there's no separate ledger entry for it).
     *
     * @param quantity           null to leave unchanged
     * @param medicineStockType  null to leave unchanged
     * @param pricePerUnit       null to leave unchanged; otherwise overrides the price recorded
     *                           for this dispatch (independent of the medicine's catalogue price)
     * @param submittedDate      null to leave unchanged; otherwise corrects the dispatch date —
     *                           must not be in the future, same rule as submit()
     * @param encodedScreenshots empty to leave existing screenshots unchanged; non-empty fully
     *                           replaces them (already compressed/encoded by the caller)
     * @param paymentStatus      null to leave unchanged; otherwise PAID/UNPAID/PARTIAL_PAYMENT —
     *                           deliberately not gated by transaction status (unlike quantity/
     *                           stock-type above): payment can be settled well after approval.
     * @param userId             null to leave unchanged; otherwise re-points the dispatch at a
     *                           different (non-admin) user
     * @param medicineId         null to leave unchanged; otherwise corrects the medicine the
     *                           dispatch was actually for
     */
    @Transactional
    public TransactionResponse updateTransaction(Long id, String notes, BigDecimal quantity,
                                                   String medicineStockType, Integer pricePerUnit,
                                                   LocalDate submittedDate,
                                                   List<String[]> encodedScreenshots,
                                                   String paymentStatus,
                                                   Long userId, Long medicineId,
                                                   String performedByUsername) {
        Transaction tx = transactionRepository.findById(id)
                .orElseThrow(() -> new ResourceNotFoundException("Transaction", id));

        String oldSnapshot = auditLogService.snapshotTransaction(tx);

        validateNotes(notes);
        tx.setNotes(notes.trim());

        if (paymentStatus != null) {
            tx.setPaymentStatus(resolvePaymentStatus(paymentStatus));
        }

        BigDecimal oldQuantity = tx.getQuantity();
        MedicineStock.MedicineStockType oldType = tx.getMedicineStockType() != null
                ? tx.getMedicineStockType() : MedicineStock.MedicineStockType.REGULAR_MEDICINE_STOCK;
        User oldUser = tx.getSubmittedBy();
        Medicine oldMedicine = tx.getMedicine();

        if (quantity != null) validateQuantity(quantity);
        BigDecimal newQuantity = quantity != null ? QuantityUtil.round(quantity) : oldQuantity;
        MedicineStock.MedicineStockType newType = medicineStockType != null
                ? resolveMedicineStockType(medicineStockType) : oldType;

        User newUser = oldUser;
        if (userId != null && !userId.equals(oldUser.getId())) {
            newUser = userRepository.findById(userId)
                    .orElseThrow(() -> new ResourceNotFoundException("User", userId));
            if (newUser.getRole() == User.Role.ADMIN) {
                throw new IllegalArgumentException("Admin user cannot hold medicine stock");
            }
        }

        Medicine newMedicine = oldMedicine;
        if (medicineId != null && !medicineId.equals(oldMedicine.getId())) {
            newMedicine = findMedicineById(medicineId);
        }

        if (pricePerUnit != null) validatePricePerUnit(pricePerUnit);
        tx.setPricePerUnit(pricePerUnit != null ? pricePerUnit : tx.getPricePerUnit());

        if (submittedDate != null) {
            validateSubmittedDate(submittedDate);
            tx.setSubmittedAt(submittedDate.atStartOfDay());
        }

        // A PENDING or APPROVED transaction still has an "active" stock deduction from submission
        // time (see submit()) that a quantity/stock-type/user/medicine change must stay consistent
        // with — a REJECTED transaction already had that deduction reversed, so editing one
        // afterward is a pure paper-record correction with nothing left to reconcile.
        boolean hasActiveDeduction = tx.getStatus() == TransactionStatus.PENDING
                || tx.getStatus() == TransactionStatus.APPROVED;
        boolean bucketChanged = newQuantity.compareTo(oldQuantity) != 0 || newType != oldType
                || !newUser.getId().equals(oldUser.getId()) || !newMedicine.getId().equals(oldMedicine.getId());
        if (hasActiveDeduction && bucketChanged) {
            reconcileStockForEdit(oldUser, oldMedicine, oldQuantity, oldType, newUser, newMedicine, newQuantity, newType);
        }

        tx.setQuantity(newQuantity);
        tx.setMedicineStockType(newType);
        tx.setSubmittedBy(newUser);
        tx.setMedicine(newMedicine);

        if (!encodedScreenshots.isEmpty()) {
            tx.getScreenshots().clear();
            for (int i = 0; i < encodedScreenshots.size(); i++) {
                tx.getScreenshots().add(TransactionScreenshot.builder()
                        .transaction(tx)
                        .data(encodedScreenshots.get(i)[0])
                        .mimeType(encodedScreenshots.get(i)[1])
                        .displayOrder(i)
                        .build());
            }
        }

        Transaction saved = transactionRepository.save(tx);

        User performedBy = userRepository.findByUsername(performedByUsername).orElse(null);
        String newSnapshot = auditLogService.snapshotTransaction(saved);
        if (!encodedScreenshots.isEmpty() && newSnapshot != null) {
            // Same count before and after would otherwise read as "no change" for a replacement.
            newSnapshot += ", screenshotsReplaced=true";
        }
        auditLogService.record(AuditLog.EntityType.TRANSACTION, saved.getId(), AuditLog.Action.UPDATE,
                saved.getSubmittedBy(), saved.getMedicine(), performedBy,
                oldSnapshot, newSnapshot);

        // Unlike submit(), an admin edit isn't checked against available stock, so it can
        // over-draw the (possibly new) bucket. Only the new bucket can go down: a re-point away
        // from the old one only credits it back.
        if (hasActiveDeduction && bucketChanged) {
            negativeStockAuditor.check(newUser, newMedicine, newType,
                    AuditLog.EntityType.TRANSACTION, saved.getId(), performedBy, "an admin edit of dispatch #" + saved.getId());
        }

        return transactionMapper.toResponse(saved);
    }

    /**
     * Keeps each affected MedicineStock.quantity consistent with the edited transaction, the
     * same way approve()'s reject branch / deleteTransaction() / deleteOwnPending() already do
     * when a transaction's effect on stock needs to be undone or replayed — this is that same
     * bookkeeping, just for a quantity/stock-type/user/medicine correction instead of a status
     * change. The old (user, medicine, type) bucket is assumed to already exist (submit() created
     * it) so reverting it throws if missing; the new bucket is created on demand if the dispatch
     * is being moved to a user/medicine/type combination that's never held stock before.
     */
    private void reconcileStockForEdit(User oldUser, Medicine oldMedicine, BigDecimal oldQty, MedicineStock.MedicineStockType oldType,
                                        User newUser, Medicine newMedicine, BigDecimal newQty, MedicineStock.MedicineStockType newType) {
        boolean sameBucket = oldUser.getId().equals(newUser.getId())
                && oldMedicine.getId().equals(newMedicine.getId())
                && oldType == newType;
        if (sameBucket) {
            MedicineStock inv = findMedicineStockByType(oldUser.getId(), oldMedicine.getId(), oldType);
            inv.setQuantity(inv.getQuantity().add(oldQty).subtract(newQty));
            medicineStockRepository.save(inv);
        } else {
            MedicineStock oldInv = findMedicineStockByType(oldUser.getId(), oldMedicine.getId(), oldType);
            oldInv.setQuantity(oldInv.getQuantity().add(oldQty));
            medicineStockRepository.save(oldInv);

            MedicineStock newInv = medicineStockRepository
                    .findByUserIdAndMedicineIdAndMedicineStockType(newUser.getId(), newMedicine.getId(), newType)
                    .orElseGet(() -> MedicineStock.builder()
                            .user(newUser).medicine(newMedicine)
                            .quantity(BigDecimal.ZERO).medicineStockType(newType).build());
            newInv.setQuantity(newInv.getQuantity().subtract(newQty));
            medicineStockRepository.save(newInv);
        }
    }

    private void validateNotes(String notes) {
        if (notes == null || notes.isBlank())
            throw new IllegalArgumentException("An adjustment note is required");
        String t = notes.trim();
        if (t.length() < 5 || t.length() > 500)
            throw new IllegalArgumentException("Note must be between 5 and 500 characters");
    }

    private void validateSubmittedDate(LocalDate date) {
        if (date != null && date.isAfter(LocalDate.now()))
            throw new IllegalArgumentException("Dispatch date cannot be in the future");
    }

    // submit() binds quantity from a multipart @RequestParam, not @RequestBody, so
    // TransactionRequest's @DecimalMin("0.1") annotation never runs (@Valid isn't applied) —
    // this is the actual enforcement. Without it, a negative quantity passes the "insufficient
    // stock" check trivially and medicineStock.subtract(negative) credits the user's own stock.
    private void validateQuantity(BigDecimal quantity) {
        if (quantity.compareTo(BigDecimal.valueOf(0.1)) < 0)
            throw new IllegalArgumentException("Quantity must be at least 0.1");
    }

    private void validatePricePerUnit(Integer pricePerUnit) {
        if (pricePerUnit <= 0)
            throw new IllegalArgumentException("Price per unit must be positive");
    }

    private User findUserByUsername(String username) {
        return userRepository.findByUsername(username)
                .orElseThrow(() -> new ResourceNotFoundException("User", username));
    }
    private Medicine findMedicineById(Long id) {
        return medicineRepository.findById(id)
                .orElseThrow(() -> new ResourceNotFoundException("Medicine", id));
    }
    private MedicineStock findMedicineStockByType(Long userId, Long medicineId, MedicineStock.MedicineStockType type) {
        return medicineStockRepository
                .findByUserIdAndMedicineIdAndMedicineStockType(userId, medicineId, type)
                .orElseThrow(() -> new ResourceNotFoundException("MedicineStock",
                        "userId=" + userId + ",medicineId=" + medicineId + ",type=" + type));
    }

    private MedicineStock.MedicineStockType resolveMedicineStockType(String rawType) {
        if (rawType == null || rawType.isBlank()) return MedicineStock.MedicineStockType.REGULAR_MEDICINE_STOCK;
        try {
            return MedicineStock.MedicineStockType.valueOf(rawType.toUpperCase());
        } catch (IllegalArgumentException e) {
            return MedicineStock.MedicineStockType.REGULAR_MEDICINE_STOCK;
        }
    }

    private Transaction.PaymentStatus resolvePaymentStatus(String rawStatus) {
        if (rawStatus == null || rawStatus.isBlank()) return Transaction.PaymentStatus.PAID;
        try {
            return Transaction.PaymentStatus.valueOf(rawStatus.toUpperCase());
        } catch (IllegalArgumentException e) {
            return Transaction.PaymentStatus.PAID;
        }
    }
}
