<?php

use Illuminate\Database\Migrations\Migration;
use Illuminate\Database\Schema\Blueprint;
use Illuminate\Support\Facades\DB;
use Illuminate\Support\Facades\Schema;

return new class extends Migration
{
    /**
     * Run the migrations.
     */
    public function up(): void
    {
        if (Schema::hasTable('course_quizzes')) {
            Schema::table('course_quizzes', function (Blueprint $table) {
                if (!Schema::hasColumn('course_quizzes', 'cognitive_level')) {
                    $table->string('cognitive_level', 32)->default('exam_standard')->after('source_label');
                }
                if (!Schema::hasColumn('course_quizzes', 'time_limit_minutes')) {
                    $table->unsignedSmallInteger('time_limit_minutes')->nullable()->after('question_count');
                }
            });
        }

        if (Schema::hasTable('course_quiz_questions')) {
            Schema::table('course_quiz_questions', function (Blueprint $table) {
                if (!Schema::hasColumn('course_quiz_questions', 'lecture_id')) {
                    $table->unsignedBigInteger('lecture_id')->nullable()->after('quiz_id');
                    $table->index('lecture_id', 'cqq_lecture_id_idx');
                }
            });

            if (Schema::hasTable('course_quizzes') && Schema::hasColumn('course_quiz_questions', 'lecture_id')) {
                $quizLectures = DB::table('course_quizzes')
                    ->whereNotNull('lecture_id')
                    ->pluck('lecture_id', 'id');

                foreach ($quizLectures as $quizId => $lecId) {
                    DB::table('course_quiz_questions')
                        ->where('quiz_id', $quizId)
                        ->whereNull('lecture_id')
                        ->update(['lecture_id' => $lecId]);
                }
            }
        }
    }

    /**
     * Reverse the migrations.
     */
    public function down(): void
    {
        if (Schema::hasTable('course_quiz_questions') && Schema::hasColumn('course_quiz_questions', 'lecture_id')) {
            Schema::table('course_quiz_questions', function (Blueprint $table) {
                $table->dropIndex('cqq_lecture_id_idx');
                $table->dropColumn('lecture_id');
            });
        }

        if (Schema::hasTable('course_quizzes')) {
            Schema::table('course_quizzes', function (Blueprint $table) {
                if (Schema::hasColumn('course_quizzes', 'time_limit_minutes')) {
                    $table->dropColumn('time_limit_minutes');
                }
                if (Schema::hasColumn('course_quizzes', 'cognitive_level')) {
                    $table->dropColumn('cognitive_level');
                }
            });
        }
    }
};
