using System.ComponentModel.DataAnnotations;
using System.Globalization;
using System.Reflection;
using System.Text.RegularExpressions;
using Microsoft.EntityFrameworkCore;
using Microsoft.EntityFrameworkCore.Metadata;
using Microsoft.EntityFrameworkCore.Storage.ValueConversion;

namespace TutorSync.Server.Database;

/// <summary>
/// Turns the limits written next to each field, such as [Range(1, 5)], into limits in the
/// database itself. The database then refuses a wrong value even if the server has a mistake.
/// </summary>
internal static class TableLimits
{
    public static void AddTo(IMutableEntityType table)
    {
        foreach (var field in table.GetProperties())
        {
            var limits = LimitsOf(field).ToList();
            if (limits.Count > 0)
            {
                table.AddCheckConstraint($"ck_{table.GetTableName()}_{field.GetColumnName()}", string.Join(" AND ", limits));
            }
        }
    }

    private static IEnumerable<string> LimitsOf(IMutableProperty field)
    {
        var column = field.GetColumnName();
        var type = Nullable.GetUnderlyingType(field.ClrType) ?? field.ClrType;
        var attributes = field.PropertyInfo?.GetCustomAttributes<ValidationAttribute>().ToList() ?? [];

        // A choice must be one of its words.
        if (type.IsEnum)
        {
            var denied = attributes.OfType<DeniedValuesAttribute>().SelectMany(a => a.Values);
            var words = Enum.GetValues(type).Cast<object?>().Except(denied).Select(choice => Words.ToDatabase(choice!.ToString()!));
            yield return $"{column} IN ({string.Join(", ", words.Select(word => $"'{word}'"))})";
        }

        foreach (var attribute in attributes)
        {
            switch (attribute)
            {
                case DeniedValuesAttribute when type.IsEnum:
                    break; // Done above.

                // The longest length is part of the column's type: varchar(120).
                case StringLengthAttribute text:
                    if (text.MinimumLength > 0) yield return $"char_length({column}) >= {text.MinimumLength}";
                    break;

                case LengthAttribute list when field.IsPrimitiveCollection:
                    yield return $"cardinality({column}) BETWEEN {list.MinimumLength} AND {list.MaximumLength}";
                    break;

                // The numbers must be of the field's own type: C# would round 100.4 to 100 before
                // comparing it with the whole number in [Range(0, 100)].
                case RangeAttribute range when range.OperandType == type:
                    yield return $"{column} {(range.MinimumIsExclusive ? ">" : ">=")} {Number(range.Minimum)}";
                    yield return $"{column} {(range.MaximumIsExclusive ? "<" : "<=")} {Number(range.Maximum)}";
                    break;

                case RegularExpressionAttribute pattern:
                    yield return $"{column} ~ '{pattern.Pattern}'";
                    break;

                default:
                    throw new NotSupportedException(
                        $"{field.DeclaringType.DisplayName()}.{field.Name}: the database does not enforce {attribute.GetType().Name} here. Add it to TableLimits.cs.");
            }
        }
    }

    private static string Number(object number) => Convert.ToString(number, CultureInfo.InvariantCulture)!;
}

/// <summary>Writes names the way the database does: "Late15Plus" becomes "late_15_plus".</summary>
internal static partial class Words
{
    public static string ToDatabase(string name) => StartOfWord().Replace(name, "_$0").ToLowerInvariant();

    [GeneratedRegex("(?<=.)[A-Z]|(?<=[A-Za-z])[0-9]")]
    private static partial Regex StartOfWord();
}

/// <summary>Stores a choice as its word, the same one as today, instead of a number nobody can read.</summary>
internal sealed class WordConverter<T>() : ValueConverter<T, string>(choice => WordOf[choice], word => ChoiceOf[word])
    where T : struct, Enum
{
    private static readonly Dictionary<T, string> WordOf =
        Enum.GetValues<T>().ToDictionary(choice => choice, choice => Words.ToDatabase(choice.ToString()));

    private static readonly Dictionary<string, T> ChoiceOf = WordOf.ToDictionary(pair => pair.Value, pair => pair.Key);
}

/// <summary>Stores a moment in UTC, whatever time zone it arrives in. It stays the same moment.</summary>
internal sealed class UtcConverter() : ValueConverter<DateTimeOffset, DateTimeOffset>(given => given.ToUniversalTime(), stored => stored);
