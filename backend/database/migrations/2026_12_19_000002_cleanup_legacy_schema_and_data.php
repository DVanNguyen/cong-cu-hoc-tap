<?php

use Illuminate\Database\Migrations\Migration;
use Illuminate\Database\Schema\Blueprint;
use Illuminate\Support\Facades\DB;
use Illuminate\Support\Facades\Schema;

return new class extends Migration
{
    /**
     * Hợp nhất schema tối giản StudyAI v3:
     * - Bổ sung category & is_edited_by_user trực tiếp vào inline_block_notes (loại bỏ phụ thuộc lecture_notes/slides).
     * - Đồng bộ concepts -> living_dictionary_entries (nếu có dữ liệu hợp lệ thuộc môn còn tồn tại).
     * - Dọn dẹp lecture mồ côi/lỗi rỗng, giữ nguyên môn học và bài giảng thật.
     * - Xóa 17 bảng legacy không còn sử dụng.
     */
    public function up(): void
    {
        // 1. Nâng cấp inline_block_notes để tự chủ 100%
        if (Schema::hasTable('inline_block_notes')) {
            Schema::table('inline_block_notes', function (Blueprint $table) {
                if (!Schema::hasColumn('inline_block_notes', 'category')) {
                    $table->string('category', 40)->default('core_explanation')->after('explanation_text');
                }
                if (!Schema::hasColumn('inline_block_notes', 'is_edited_by_user')) {
                    $table->boolean('is_edited_by_user')->default(false)->after('jumped_non_linear');
                }
            });

            // Backfill category & is_edited_by_user từ lecture_notes + slides trước khi xóa bảng cũ
            if (Schema::hasTable('lecture_notes') && Schema::hasTable('slides')) {
                $notesMeta = DB::table('lecture_notes as ln')
                    ->join('slides as s', 'ln.slide_id', '=', 's.id')
                    ->select('s.lecture_id', 'ln.bullet_content', 'ln.term_explanations', 'ln.is_edited_by_user')
                    ->get();

                $metaMap = [];
                foreach ($notesMeta as $row) {
                    $key = ((int) $row->lecture_id) . '|' . trim((string) $row->bullet_content);
                    $decoded = json_decode((string) ($row->term_explanations ?? '{}'), true);
                    $cat = is_array($decoded) ? (string) ($decoded['category'] ?? 'core_explanation') : 'core_explanation';
                    if ($cat === '') {
                        $cat = 'core_explanation';
                    }
                    $metaMap[$key] = [
                        'category' => substr($cat, 0, 40),
                        'is_edited_by_user' => (bool) ($row->is_edited_by_user ?? false),
                    ];
                }

                $inlineRows = DB::table('inline_block_notes')->get();
                foreach ($inlineRows as $in) {
                    $key = ((int) $in->lecture_id) . '|' . trim((string) $in->explanation_text);
                    $meta = $metaMap[$key] ?? null;
                    $editedByTime = !empty($in->updated_at) && !empty($in->created_at)
                        && (strtotime((string) $in->updated_at) - strtotime((string) $in->created_at)) >= 2;
                    $updates = [];
                    if ($meta !== null) {
                        $updates['category'] = $meta['category'];
                        $updates['is_edited_by_user'] = $meta['is_edited_by_user'] || $editedByTime;
                    } elseif ($editedByTime) {
                        $updates['is_edited_by_user'] = true;
                    }
                    if (!empty($updates)) {
                        DB::table('inline_block_notes')->where('id', $in->id)->update($updates);
                    }
                }
            } else {
                DB::table('inline_block_notes')
                    ->whereColumn('updated_at', '>', 'created_at')
                    ->update(['is_edited_by_user' => true]);
            }
        }

        // 2. Đồng bộ concepts hợp lệ sang living_dictionary_entries trước khi xóa bảng legacy
        if (Schema::hasTable('concepts') && Schema::hasTable('living_dictionary_entries') && Schema::hasTable('courses')) {
            $validCourseIds = DB::table('courses')->pluck('id')->map(fn ($id) => (int) $id)->all();
            if (!empty($validCourseIds)) {
                $conceptsQuery = DB::table('concepts as c')->whereIn('c.course_id', $validCourseIds);
                $hasDict = Schema::hasTable('dictionary_entries');
                $hasExt = Schema::hasTable('external_references');

                if ($hasDict) {
                    $conceptsQuery
                        ->leftJoin('dictionary_entries as de', 'c.id', '=', 'de.concept_id')
                        ->select(
                            'c.id',
                            'c.course_id',
                            'c.canonical_name',
                            'c.name',
                            'c.definition_summary',
                            'c.first_defined_lecture_order',
                            'c.first_defined_slide_id',
                            'de.lecturer_oral_explanation',
                            'de.ai_deep_explanation',
                            'de.intuition_example'
                        );
                } else {
                    $conceptsQuery->select(
                        'c.id',
                        'c.course_id',
                        'c.canonical_name',
                        'c.name',
                        'c.definition_summary',
                        'c.first_defined_lecture_order',
                        'c.first_defined_slide_id'
                    );
                }

                $concepts = $conceptsQuery->get();
                foreach ($concepts as $cc) {
                    $termName = trim((string) ($cc->canonical_name ?: $cc->name));
                    if ($termName === '') {
                        continue;
                    }
                    $alreadyExists = DB::table('living_dictionary_entries')
                        ->where('course_id', (int) $cc->course_id)
                        ->whereRaw('LOWER(term) = ?', [mb_strtolower($termName)])
                        ->exists();
                    if ($alreadyExists) {
                        continue;
                    }

                    $refs = [];
                    if ($hasExt) {
                        $refs = DB::table('external_references')
                            ->where('concept_id', $cc->id)
                            ->orderByDesc('final_rank_score')
                            ->get()
                            ->map(fn ($r) => [
                                'domain' => (string) ($r->domain_name ?: $r->source_provider ?: 'Học thuật'),
                                'badge' => (string) ($r->citation_badge ?: 'Tài liệu tham khảo'),
                                'title' => (string) $r->title,
                                'excerpt' => (string) ($r->snippet_summary ?: ''),
                                'url' => (string) $r->url,
                            ])
                            ->values()
                            ->all();
                    }

                    $lecNo = (int) ($cc->first_defined_lecture_order ?: 1);
                    $slideNo = (int) ($cc->first_defined_slide_id ?: 1);
                    $aiExp = trim((string) (($cc->ai_deep_explanation ?? null) ?: $cc->definition_summary ?: $termName));
                    $ctx = trim((string) (($cc->lecturer_oral_explanation ?? null) ?: $cc->definition_summary ?: $termName));
                    $example = isset($cc->intuition_example) && $cc->intuition_example ? (string) $cc->intuition_example : null;

                    DB::table('living_dictionary_entries')->insert([
                        'course_id' => (int) $cc->course_id,
                        'lecture_id' => $lecNo,
                        'slide_number' => $slideNo,
                        'origin_label' => "Bài {$lecNo} • Slide {$slideNo}",
                        'term' => mb_substr($termName, 0, 220),
                        'context_quote' => $ctx,
                        'ai_explanation' => $aiExp,
                        'code_example' => null,
                        'simple_followup' => $example,
                        'pitfall_followup' => null,
                        'trusted_sources_json' => json_encode($refs, JSON_UNESCAPED_UNICODE),
                        'is_mastered' => false,
                        'is_new' => false,
                        'created_at' => now(),
                        'updated_at' => now(),
                    ]);
                }
            }
        }

        // 3. Dọn dẹp lecture mồ côi / lỗi rỗng & dữ liệu con mồ côi
        $validCourseIds = Schema::hasTable('courses')
            ? DB::table('courses')->pluck('id')->map(fn ($id) => (int) $id)->all()
            : [];

        if (Schema::hasTable('lectures')) {
            if (empty($validCourseIds)) {
                DB::table('lectures')->delete();
            } else {
                DB::table('lectures')
                    ->whereNull('course_id')
                    ->orWhereNotIn('course_id', $validCourseIds)
                    ->delete();
            }

            if (Schema::hasTable('lecture_slide_blocks')) {
                $lecturesWithBlocks = DB::table('lecture_slide_blocks')
                    ->distinct()
                    ->pluck('lecture_id')
                    ->map(fn ($id) => (int) $id)
                    ->all();

                $failedEmptyQuery = DB::table('lectures')->where('processing_status', 'failed');
                if (!empty($lecturesWithBlocks)) {
                    $failedEmptyQuery->whereNotIn('id', $lecturesWithBlocks);
                }
                $failedEmptyQuery->delete();
            }
        }

        $validLectureIds = Schema::hasTable('lectures')
            ? DB::table('lectures')->pluck('id')->map(fn ($id) => (int) $id)->all()
            : [];

        foreach (['lecture_slide_blocks', 'inline_block_notes', 'block_concept_highlights'] as $lecChildTable) {
            if (Schema::hasTable($lecChildTable)) {
                if (empty($validLectureIds)) {
                    DB::table($lecChildTable)->delete();
                } else {
                    DB::table($lecChildTable)->whereNotIn('lecture_id', $validLectureIds)->delete();
                }
            }
        }

        foreach (['course_mindmap_leaves', 'course_mindmap_branches', 'course_quizzes', 'course_slide_vaults'] as $courseChildTable) {
            if (Schema::hasTable($courseChildTable)) {
                if (empty($validCourseIds)) {
                    DB::table($courseChildTable)->delete();
                } else {
                    DB::table($courseChildTable)->whereNotIn('course_id', $validCourseIds)->delete();
                }
            }
        }

        if (Schema::hasTable('course_quizzes') && !empty($validLectureIds)) {
            DB::table('course_quizzes')
                ->whereNotNull('lecture_id')
                ->whereNotIn('lecture_id', $validLectureIds)
                ->update(['lecture_id' => null]);
        }

        if (Schema::hasTable('course_mindmap_branches') && !empty($validLectureIds)) {
            DB::table('course_mindmap_branches')
                ->whereNotNull('lecture_id')
                ->whereNotIn('lecture_id', $validLectureIds)
                ->update(['lecture_id' => null]);
        }

        // 4. Xóa FK & cột thừa trên bảng courses
        if (Schema::hasTable('courses')) {
            try {
                Schema::table('courses', function (Blueprint $table) {
                    $table->dropForeign(['user_id']);
                });
            } catch (\Throwable $e) {
                // Không có FK user_id trên DB hiện tại
            }

            Schema::table('courses', function (Blueprint $table) {
                if (Schema::hasColumn('courses', 'user_id')) {
                    $table->dropColumn('user_id');
                }
                if (Schema::hasColumn('courses', 'syllabus_keywords')) {
                    $table->dropColumn('syllabus_keywords');
                }
            });
        }

        // 5. Xóa 17 bảng legacy không còn sử dụng
        Schema::disableForeignKeyConstraints();
        try {
            $tablesToDrop = [
                'concept_occurrences',
                'concept_relations',
                'dictionary_entries',
                'external_references',
                'concepts',
                'lecture_notes',
                'slide_alignments',
                'transcript_segments',
                'evidences',
                'slides',
                'lecturer_voiceprints',
                'task_milestones',
                'tasks',
                'raw_messages',
                'ai_jobs',
                'personal_access_tokens',
                'users',
            ];
            foreach ($tablesToDrop as $tableName) {
                Schema::dropIfExists($tableName);
            }
        } finally {
            Schema::enableForeignKeyConstraints();
        }
    }

    public function down(): void
    {
        // Migration dọn dẹp một chiều, không khôi phục bảng legacy cũ.
    }
};
